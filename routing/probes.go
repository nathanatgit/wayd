// SPDX-License-Identifier: GPL-3.0-or-later
package routing

import (
	"context"
	"errors"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/dlclark/regexp2"
	"github.com/metacubex/mihomo/adapter"
	C "github.com/metacubex/mihomo/constant"
)

// delayUnknown marks a node with no probe result: the wrapped Mihomo proxy answers for it, as if WAYD never wrapped it.
const delayUnknown = -2

// measuredProxy feeds user-requested probe results to automatic groups (url-test, fallback) across engine restarts and
// into the running engine. Probes are explicit; importing or validating a profile never generates one.
type measuredProxy struct {
	C.Proxy
	delay atomic.Int32
}

func newMeasured(p C.Proxy, delays map[string]int) *measuredProxy {
	m := &measuredProxy{Proxy: p}
	m.delay.Store(delayUnknown)
	if d, ok := delays[p.Name()]; ok {
		m.set(d)
	}
	return m
}

// set records one probe result: a negative delay means the probe failed.
func (p *measuredProxy) set(d int) {
	switch {
	case d < 0:
		d = -1
	case d > 65534:
		d = 65534
	}
	p.delay.Store(int32(d))
}

func (p *measuredProxy) AliveForTestUrl(u string) bool {
	d := p.delay.Load()
	if d == delayUnknown {
		return p.Proxy.AliveForTestUrl(u)
	}
	return d >= 0
}
func (p *measuredProxy) LastDelayForTestUrl(u string) uint16 {
	d := p.delay.Load()
	if d == delayUnknown {
		return p.Proxy.LastDelayForTestUrl(u)
	}
	if d < 0 {
		return 65535
	}
	return uint16(d)
}

func filterMembers(group map[string]any, members []string, proxies map[string]C.Proxy) ([]string, error) {
	compile := func(key string) ([]*regexp2.Regexp, error) {
		s := stringValue(group[key])
		if len(s) > 2048 {
			return nil, ErrProfile
		}
		out := []*regexp2.Regexp{}
		if s == "" {
			return out, nil
		}
		for _, part := range strings.Split(s, "`") {
			r, e := regexp2.Compile(part, regexp2.None)
			if e != nil {
				return nil, ErrProfile
			}
			r.MatchTimeout = 20 * time.Millisecond
			out = append(out, r)
		}
		return out, nil
	}
	include, e := compile("filter")
	if e != nil {
		return nil, e
	}
	exclude, e := compile("exclude-filter")
	if e != nil {
		return nil, e
	}
	out := []string{}
	seen := map[string]bool{}
	for _, name := range members {
		if seen[name] {
			continue
		}
		seen[name] = true
		allowed := len(include) == 0
		for _, r := range include {
			ok, e := r.MatchString(name)
			if e != nil {
				return nil, ErrProfile
			}
			allowed = allowed || ok
		}
		for _, r := range exclude {
			ok, e := r.MatchString(name)
			if e != nil {
				return nil, ErrProfile
			}
			if ok {
				allowed = false
			}
		}
		if allowed {
			out = append(out, name)
		}
	}
	return out, nil
}

// MaxLatencyNodes bounds one latency request; the screen sends one group (or one node) at a time.
const MaxLatencyNodes = 1024

// testLatency probes the named leaf nodes of the profile, 16 at a time, each with its own short-lived adapter. It needs
// no compiled rules or groups, so it is cheap enough to run per group while the VPN is up: WAYD's own sockets never
// enter its tunnel. A failed probe is -1; names that are not leaf nodes are left out.
func testLatency(b ExtensionBundle, raw map[string]any, names []string, address string) (map[string]int, error) {
	u, e := url.Parse(address)
	if e != nil || u.Scheme != "https" || u.Hostname() == "" || u.User != nil {
		return nil, errors.New("https_test_url_required")
	}
	if len(names) == 0 || len(names) > MaxLatencyNodes {
		return nil, ErrProfile
	}
	ps, _, e := leafProxies(b, raw)
	if e != nil {
		return nil, e
	}
	wanted := map[string]bool{}
	for _, n := range names {
		wanted[n] = true
	}
	var mu sync.Mutex
	var wg sync.WaitGroup
	gate := make(chan struct{}, 16)
	out := map[string]int{}
	for _, m := range ps {
		name := stringValue(m["name"])
		if !wanted[name] || !label(name) || !safeProxy(m) {
			continue
		}
		delete(wanted, name)
		wg.Add(1)
		go func(name string, m map[string]any) {
			defer wg.Done()
			gate <- struct{}{}
			defer func() { <-gate }()
			delay := -1
			if p, e := adapter.ParseProxy(m); e == nil {
				ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
				if d, e := p.URLTest(ctx, address, nil); e == nil {
					delay = int(d)
				}
				cancel()
				_ = p.Close()
			}
			mu.Lock()
			out[name] = delay
			mu.Unlock()
		}(name, m)
	}
	wg.Wait()
	return out, nil
}

// staticGroups estimates, without building adapters, which member each group uses, the way Mihomo's groups decide it
// from the stored probe results. The screen shows this while the VPN is off; the running engine reports its own choice.
type staticGroup struct {
	kind     string
	members  []string
	selected string
	fixed    string
}
type staticGroups struct {
	delays map[string]int
	groups map[string]staticGroup
}

// alive and rank follow Mihomo: a node with no result counts as alive with the worst delay; a group member has no result
// of its own (groups are not probed), exactly as in the engine.
func (v staticGroups) alive(name string) bool {
	d, ok := v.delays[name]
	return !ok || d >= 0
}
func (v staticGroups) rank(name string) int {
	if d, ok := v.delays[name]; ok && d >= 0 {
		return d
	}
	return 65535
}

func (v staticGroups) now(name string, depth int) string {
	g, ok := v.groups[name]
	if !ok || depth > 32 || len(g.members) == 0 {
		return ""
	}
	switch g.kind {
	case "select":
		return g.selected
	case "url-test":
		if g.fixed != "" && v.alive(g.fixed) {
			return g.fixed
		}
		best := g.members[0]
		for _, m := range g.members[1:] {
			if v.alive(m) && v.rank(m) < v.rank(best) {
				best = m
			}
		}
		return best
	case "fallback":
		if g.fixed != "" && v.alive(g.fixed) {
			return g.fixed
		}
		for _, m := range g.members {
			if v.alive(m) {
				return m
			}
		}
		return g.members[0]
	}
	return ""
}
