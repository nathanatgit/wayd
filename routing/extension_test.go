package routing

import (
	"bytes"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestProviderResourceHasSeparateBound(t *testing.T) {
	data := append([]byte("payload: ['+.example.net']\n#"), bytes.Repeat([]byte("x\n#"), 1500000)...)
	if _, e := decodeSource(data); e == nil {
		t.Fatal("source bound bypassed")
	}
	if _, e := decodeYaml(data, 8*1024*1024); e != nil {
		t.Fatal("valid larger provider rejected")
	}
}

func TestSharedGeoIpFeedsRoutingAndLookup(t *testing.T) {
	path := os.Getenv("WAYD_PRIVATE_GEOIP")
	if path == "" {
		t.Skip("optional verified GeoIP fixture")
	}
	data, e := os.ReadFile(path)
	if e != nil {
		t.Fatal("fixture unavailable")
	}
	request, _ := json.Marshal(map[string]any{"action": "geoip-load", "database": data})
	loaded := ExtensionCommand(nil, request)
	if !bytes.Contains(loaded, []byte(`"ok":true`)) {
		t.Fatal("load failed")
	}
	lookup := ExtensionCommand(nil, []byte(`{"action":"geoip-lookup","ip":"223.5.5.5"}`))
	var result struct {
		Country string `json:"country"`
	}
	if json.Unmarshal(lookup, &result) != nil || len(result.Country) != 2 {
		t.Fatal("lookup failed")
	}
	source := []byte("rules: ['GEOIP," + result.Country + ",REJECT', 'MATCH,DIRECT']")
	bundle, _ := encodeBundle(ExtensionBundle{Source: source})
	engine, e := New(bundle)
	if e != nil {
		t.Fatal(e)
	}
	defer engine.Close()
	route, e := engine.Select(Metadata{Destination: netip.MustParseAddrPort("223.5.5.5:443")})
	if e != nil || route.Kind != "Blocked" {
		t.Fatal("routing did not reuse shared GeoIP")
	}
	unknown := ExtensionCommand(nil, []byte(`{"action":"geoip-lookup","ip":"192.168.1.1"}`))
	if string(unknown) != `{"country":""}` {
		t.Fatal("private address received a country")
	}
	bad := ExtensionCommand(nil, []byte(`{"action":"geoip-load","database":"aW52YWxpZA=="}`))
	if !bytes.Contains(bad, []byte("error")) {
		t.Fatal("invalid database accepted")
	}
	if !bytes.Equal(lookup, ExtensionCommand(nil, []byte(`{"action":"geoip-lookup","ip":"223.5.5.5"}`))) {
		t.Fatal("invalid update replaced working database")
	}
}

func TestExtensionCommonProtocolsAndNestedGroups(t *testing.T) {
	source := []byte(`port: 7890
tun: {enable: true}
dns: {enable: true}
proxies:
 - {name: s, type: ss, server: test.example, port: 443, cipher: aes-128-gcm, password: example}
 - {name: v, type: vless, server: test.example, port: 443, uuid: 00000000-0000-0000-0000-000000000001, tls: true}
 - {name: h, type: hysteria2, server: test.example, port: 443, password: example}
proxy-groups:
 - {name: auto, type: url-test, proxies: [s,v,h]}
 - {name: selected, type: select, proxies: [auto, REJECT]}
rules: ['DOMAIN-SUFFIX,example.net,selected','MATCH,REJECT']
`)
	o, e := InspectExtension(source)
	if e != nil || len(o.Proxies) != 3 || len(o.Overrides) != 3 {
		t.Fatal("overview", e)
	}
	b, _ := encodeBundle(ExtensionBundle{Source: source, Selections: map[string]string{"selected": "REJECT"}, Mode: "rule"})
	engine, e := New(b)
	if e != nil {
		t.Fatal(e)
	}
	defer engine.Close()
	route, e := engine.Select(Metadata{Destination: netip.MustParseAddrPort("192.0.2.1:443"), Host: "api.example.net"})
	if e != nil || route.Kind != "Blocked" {
		t.Fatal(route, e)
	}
}
func TestSelectGroupAppliesToTheNextConnection(t *testing.T) {
	source := []byte(`proxies:
 - {name: a, type: http, server: 127.0.0.1, port: 1}
 - {name: b, type: http, server: 127.0.0.1, port: 2}
proxy-groups:
 - {name: g, type: select, proxies: [a, b]}
 - {name: auto, type: url-test, proxies: [a, b]}
rules: ['MATCH,g']
`)
	bundle, e := encodeBundle(ExtensionBundle{Source: source, Mode: "rule"})
	if e != nil {
		t.Fatal(e)
	}
	engine, e := New(bundle)
	if e != nil {
		t.Fatal(e)
	}
	defer engine.Close()
	meta := Metadata{Destination: netip.MustParseAddrPort("192.0.2.1:443"), Host: "api.example.net"}
	route, e := engine.Select(meta)
	if e != nil || route.Name != "a" || route.Kind != "Proxied" {
		t.Fatal(route, e)
	}
	if e = engine.SetSelection("g", "b"); e != nil {
		t.Fatal(e)
	}
	route, e = engine.Select(meta)
	if e != nil || route.Name != "b" {
		t.Fatal(route, e)
	}
	if engine.SetSelection("g", "missing") == nil || engine.SetSelection("g", "") == nil || engine.SetSelection("auto", "missing") == nil || engine.SetSelection("nope", "a") == nil {
		t.Fatal("accepted a selection the running engine cannot apply")
	}
}

func TestUrlTestFollowsProbesAndPins(t *testing.T) {
	source := []byte(`proxies:
 - {name: a, type: http, server: 127.0.0.1, port: 1}
 - {name: b, type: http, server: 127.0.0.1, port: 2}
 - {name: c, type: http, server: 127.0.0.1, port: 3}
proxy-groups:
 - {name: auto, type: url-test, proxies: [a, b, c], tolerance: 0}
 - {name: fb, type: fallback, proxies: [a, b, c]}
 - {name: g, type: select, proxies: [auto, fb, DIRECT]}
rules: ['MATCH,auto']
`)
	bundle, _ := encodeBundle(ExtensionBundle{Source: source, Delays: map[string]int{"a": 300, "b": 120, "c": -1}})
	engine, e := New(bundle)
	if e != nil {
		t.Fatal(e)
	}
	defer engine.Close()
	meta := Metadata{Destination: netip.MustParseAddrPort("192.0.2.1:443")}
	name := func() string {
		r, e := engine.Select(meta)
		if e != nil {
			t.Fatal(e)
		}
		return r.Name
	}
	if name() != "b" {
		t.Fatal("url-test did not pick the fastest stored result")
	}
	// New probe results reach the running group at once.
	engine.SetDelays(map[string]int{"a": 50, "b": -1})
	if name() != "a" {
		t.Fatal("url-test ignored live probe results")
	}
	if e = engine.SetSelection("auto", "c"); e != nil {
		t.Fatal(e)
	}
	// A pinned member that failed its probe is skipped, as in Mihomo.
	if name() != "a" {
		t.Fatal("dead pinned member used")
	}
	engine.SetDelays(map[string]int{"c": 400})
	if name() != "c" || engine.Groups()["auto"].Fixed != "c" || engine.Groups()["auto"].Now != "c" {
		t.Fatal("pin not honored", engine.Groups()["auto"])
	}
	if e = engine.SetSelection("auto", ""); e != nil || name() != "a" || engine.Groups()["auto"].Fixed != "" {
		t.Fatal("unpin failed")
	}
	if engine.Groups()["fb"].Now != "a" || engine.Groups()["g"].Now != "auto" {
		t.Fatal("group view", engine.Groups())
	}
}

func TestInspectReportsChoiceAndConfigureStoresProbes(t *testing.T) {
	source := []byte(`proxies:
 - {name: a, type: http, server: 127.0.0.1, port: 1, udp: true}
 - {name: b, type: http, server: 127.0.0.1, port: 2}
proxy-providers:
  p: {type: inline, payload: [{name: x, type: http, server: 127.0.0.1, port: 4}]}
proxy-groups:
 - {name: auto, type: url-test, use: [p], include-all-proxies: true, url: 'https://example.net/204'}
rules: ['MATCH,auto']
`)
	bundle, _ := encodeBundle(ExtensionBundle{Source: source})
	inspect := func(b []byte) ExtensionOverview {
		o, e := InspectExtension(b)
		if e != nil {
			t.Fatal(e)
		}
		return o
	}
	o := inspect(bundle)
	g := o.Groups[0]
	if len(o.Proxies) != 3 || o.Proxies[0]["udp"] != true || fmt.Sprint(g["members"]) != "[x a b]" || g["now"] != "x" || g["url"] != "https://example.net/204" {
		t.Fatal(o.Proxies, g)
	}
	var reply struct {
		Bundle []byte `json:"bundle"`
	}
	request, _ := json.Marshal(map[string]any{"action": "configure", "delays": map[string]int{"x": -1, "a": 200, "b": 90}})
	if json.Unmarshal(ExtensionCommand(bundle, request), &reply) != nil || len(reply.Bundle) == 0 {
		t.Fatal("delays not stored")
	}
	if g = inspect(reply.Bundle).Groups[0]; g["now"] != "b" {
		t.Fatal("estimate ignored probes", g)
	}
	request, _ = json.Marshal(map[string]any{"action": "configure", "selections": map[string]string{"auto": "a"}})
	json.Unmarshal(ExtensionCommand(reply.Bundle, request), &reply)
	if g = inspect(reply.Bundle).Groups[0]; g["now"] != "a" || g["fixed"] != "a" || g["selected"] != "" {
		t.Fatal("pin not stored", g)
	}
	pinned := bytes.Clone(reply.Bundle)
	request, _ = json.Marshal(map[string]any{"action": "configure", "selections": map[string]string{"auto": ""}})
	json.Unmarshal(ExtensionCommand(pinned, request), &reply)
	if g = inspect(reply.Bundle).Groups[0]; g["fixed"] != "" || g["now"] != "b" {
		t.Fatal("unpin not stored", g)
	}
	engine, e := New(pinned)
	if e != nil {
		t.Fatal(e)
	}
	defer engine.Close()
	if engine.Groups()["auto"].Fixed != "a" {
		t.Fatal("stored pin not applied at start")
	}
	if !bytes.Contains(ExtensionCommand(bundle, []byte(`{"action":"latency","url":"http://example.net","names":["a"]}`)), []byte("latency_failed")) {
		t.Fatal("plain-http probe URL accepted")
	}
}

func TestLatencyProbesOnlyNamedNodes(t *testing.T) {
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(204) }))
	defer server.Close()
	source := []byte(`proxies:
 - {name: dead, type: http, server: 127.0.0.1, port: 1}
 - {name: other, type: http, server: 127.0.0.1, port: 1}
proxy-groups:
 - {name: g, type: select, proxies: [dead, other]}
rules: ['MATCH,g']
`)
	bundle, _ := encodeBundle(ExtensionBundle{Source: source})
	request, _ := json.Marshal(map[string]any{"action": "latency", "url": server.URL, "names": []string{"dead", "g", "missing"}})
	var reply struct {
		Delays map[string]int `json:"delays"`
	}
	if json.Unmarshal(ExtensionCommand(bundle, request), &reply) != nil || len(reply.Delays) != 1 || reply.Delays["dead"] != -1 {
		t.Fatal(reply.Delays)
	}
}

func TestExtensionResourcesRequiredAndInlineRules(t *testing.T) {
	useGeoHome(t)
	source := []byte("rule-providers:\n  test: {type: http, behavior: domain, url: 'https://example.net/rules.yaml'}\nrules: ['RULE-SET,test,REJECT','MATCH,DIRECT']")
	b, _ := encodeBundle(ExtensionBundle{Source: source})
	if _, e := New(b); e == nil {
		t.Fatal("missing resource accepted")
	}
	var q map[string]any
	_ = json.Unmarshal(ExtensionCommand(source, []byte(`{"action":"inspect"}`)), &q)
	if len(q["resources"].([]any)) != 1 {
		t.Fatal("resource preview")
	}
	b, _ = encodeBundle(ExtensionBundle{Source: source, Resources: map[string][]byte{"rule-providers:test": []byte("payload:\n  - '+.example.net'\n")}, Mode: "rule"})
	engine, e := New(b)
	if e != nil {
		t.Fatal(e)
	}
	defer engine.Close()
	route, e := engine.Select(Metadata{Destination: netip.MustParseAddrPort("192.0.2.1:443"), Host: "api.example.net"})
	if e != nil || route.Kind != "Blocked" {
		t.Fatal(route, e)
	}
}
func TestExtensionBadResourcesAndCyclesFailClosed(t *testing.T) {
	for _, source := range []string{"rule-providers: {a: {type: http, url: 'file:///private'}}\nrules: ['MATCH,DIRECT']", "proxy-groups: [{name: a, type: select, proxies: [a]}]\nrules: ['MATCH,a']"} {
		b, _ := encodeBundle(ExtensionBundle{Source: []byte(source)})
		if _, e := New(b); e == nil {
			t.Fatal("unsafe profile accepted")
		}
	}
}
func TestPrivateDownloadedProfile(t *testing.T) {
	path := os.Getenv("WAYD_PRIVATE_PROFILE")
	if path == "" {
		t.Skip("optional local credential-bearing fixture")
	}
	data, e := os.ReadFile(path)
	if e != nil {
		t.Fatal("fixture unavailable")
	}
	o, e := InspectExtension(data)
	if e != nil {
		t.Fatal("inspection failed", e)
	}
	t.Logf("profile counts: %d proxies, %d groups, %d rules, %d resources", len(o.Proxies), len(o.Groups), len(o.Rules), len(o.Resources))
}

// Explicitly requested private fixtures for Android live network integration.
// Never print node names, addresses, credentials or profile bytes.
func TestExportPrivateLiveNodeFixtures(t *testing.T) {
	dir := os.Getenv("WAYD_PRIVATE_LIVE_NODE_DIR")
	if dir == "" {
		t.Skip("optional private live network fixture export")
	}
	data, e := os.ReadFile(os.Getenv("WAYD_PRIVATE_PROFILE"))
	if e != nil {
		t.Fatal("fixture unavailable")
	}
	raw, e := decodeSource(data)
	if e != nil {
		t.Fatal("fixture invalid")
	}
	nodes, e := objects(raw["proxies"])
	if e != nil {
		t.Fatal("nodes invalid")
	}
	if os.MkdirAll(dir, 0700) != nil {
		t.Fatal("fixture directory")
	}
	for index, node := range nodes {
		source, _ := json.Marshal(map[string]any{"proxies": []any{node}, "rules": []string{"MATCH," + stringValue(node["name"])}})
		bundle, e := encodeBundle(ExtensionBundle{Source: source, Mode: "rule"})
		if e != nil {
			t.Fatal("fixture encode")
		}
		engine, e := New(bundle)
		if e != nil {
			t.Fatal("fixture compile")
		}
		engine.Close()
		if os.WriteFile(filepath.Join(dir, fmt.Sprintf("node-%02d.bundle", index+1)), bundle, 0600) != nil {
			t.Fatal("fixture write")
		}
	}
	t.Logf("prepared %d private node fixtures", len(nodes))
}

func TestPrivateProfileWithDownloadedResources(t *testing.T) {
	if os.Getenv("WAYD_PRIVATE_DOWNLOADS") != "1" {
		t.Skip("explicit resource download fixture")
	}
	data, e := os.ReadFile(os.Getenv("WAYD_PRIVATE_PROFILE"))
	if e != nil {
		t.Fatal("fixture unavailable")
	}
	o, e := InspectExtension(data)
	if e != nil {
		t.Fatal("inspection", e)
	}
	resources := map[string][]byte{}
	client := &http.Client{Timeout: 90 * time.Second}
	for _, r := range o.Resources {
		if r.Key == "geoip" && os.Getenv("WAYD_PRIVATE_GEOIP") != "" {
			v, e := os.ReadFile(os.Getenv("WAYD_PRIVATE_GEOIP"))
			if e != nil {
				t.Fatal("geoip fixture")
			}
			resources[r.Key] = v
			continue
		}
		cacheDir := os.Getenv("WAYD_PRIVATE_RESOURCE_DIR")
		cachePath := filepath.Join(cacheDir, fmt.Sprintf("%x", sha256.Sum256([]byte(r.URL))))
		if cacheDir != "" {
			if saved, e := os.ReadFile(cachePath); e == nil {
				resources[r.Key] = saved
				continue
			}
		}
		response, e := client.Get(r.URL)
		if e != nil {
			t.Fatal("resource request failed", r.Key)
		}
		if response.StatusCode != 200 {
			response.Body.Close()
			t.Fatal("resource status", r.Key, response.StatusCode)
		}
		content, e := io.ReadAll(io.LimitReader(response.Body, 32*1024*1024+1))
		response.Body.Close()
		if e != nil || len(content) > 32*1024*1024 {
			t.Fatal("resource size", r.Key)
		}
		resources[r.Key] = content
		if cacheDir != "" {
			_ = os.MkdirAll(cacheDir, 0700)
			_ = os.WriteFile(cachePath, content, 0600)
		}
	}
	bundle, e := encodeBundle(ExtensionBundle{Source: data, Resources: resources, Mode: "rule"})
	if e != nil {
		t.Fatal("bundle", e)
	}
	engine, e := New(bundle)
	if e != nil {
		t.Fatal("compile", e)
	}
	defer engine.Close()
	if out := os.Getenv("WAYD_PRIVATE_BUNDLE"); out != "" {
		if os.WriteFile(out, bundle, 0600) != nil {
			t.Fatal("bundle write")
		}
	}
	t.Logf("compiled user profile: %d proxy nodes, %d groups, %d downloaded resources, %d compiled rules", len(o.Proxies), len(o.Groups), len(resources), len(engine.extension.rules))
}
