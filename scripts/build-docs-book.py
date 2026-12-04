#!/usr/bin/env python3
"""Build docs/book.html: every WAYD Markdown doc in one offline page.

Usage: python scripts/build-docs-book.py
Stdlib only; no network. Re-run after editing any .md file.
"""
import html
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "docs", "book.html")

# (group, path) in reading order. Logs are appended automatically.
ORDER = [
    ("Start", "README.md"),
    ("Start", "AGENTS.md"),
    ("Start", "docs/HANDOFF.md"),
    ("Product", "docs/PRODUCT.md"),
    ("Product", "docs/SECURITY.md"),
    ("Architecture", "docs/ARCHITECTURE.md"),
    ("Architecture", "docs/architecture/data-model.md"),
    ("Architecture", "docs/architecture/capture.md"),
    ("Architecture", "docs/architecture/privilege.md"),
    ("Architecture", "docs/architecture/analysis.md"),
    ("Architecture", "docs/architecture/ai.md"),
    ("Architecture", "docs/architecture/apk-scanner.md"),
    ("Architecture", "docs/architecture/blocking.md"),
    ("Architecture", "docs/architecture/content-control.md"),
    ("Architecture", "docs/architecture/rule-sets.md"),
    ("Architecture", "docs/architecture/clash.md"),
    ("Architecture", "docs/architecture/testing.md"),
    ("Components", "routing/README.md"),
    ("Components", "tools/promptlab/README.md"),
    ("Components", "tools/rwprobe/README.md"),
    ("Decisions", "docs/DECISIONS.md"),
]


def doc_id(path):
    return re.sub(r"[^a-z0-9]+", "-", path.lower().removesuffix(".md")).strip("-")


def slug(text):
    """GitHub-style heading anchor."""
    text = re.sub(r"<[^>]+>", "", text)
    text = re.sub(r"[`*_\[\]()]", "", text).strip().lower()
    text = re.sub(r"[^\w\- ]", "", text, flags=re.UNICODE)
    return text.replace(" ", "-")


class Renderer:
    def __init__(self, path, docs):
        self.path = path
        self.id = doc_id(path)
        self.docs = docs  # set of known md paths
        self.headings = []
        self.seen = {}

    # ---------- links ----------
    def resolve(self, target):
        if re.match(r"^[a-z]+:", target):
            return target, True
        base = os.path.dirname(self.path)
        path, _, frag = target.partition("#")
        if not path:
            return "#" + self.id + "--" + frag if frag else "#" + self.id, False
        full = os.path.normpath(os.path.join(base, path)).replace("\\", "/")
        if full in self.docs:
            return "#" + doc_id(full) + ("--" + frag if frag else ""), False
        # Folder link (e.g. logs/) → first doc inside it.
        inside = sorted(d for d in self.docs if d.startswith(full.rstrip("/") + "/"))
        if inside:
            return "#" + doc_id(inside[0]), False
        # Plain file: link relative to docs/book.html.
        rel = os.path.relpath(os.path.join(ROOT, full), os.path.dirname(OUT)).replace("\\", "/")
        return rel + ("#" + frag if frag else ""), True

    def fix_html_paths(self, raw):
        def rep(m):
            url, ext = self.resolve(m.group(2))
            return m.group(1) + html.escape(url, quote=True) + m.group(3)
        raw = re.sub(r'(\b(?:src|href)=")([^"]+)(")', rep, raw)
        raw = re.sub(r'<a id="([^"]+)"></a>',
                     lambda m: f'<a id="{self.id}--{m.group(1)}"></a>', raw)
        return raw

    # ---------- inline ----------
    def inline(self, text):
        out, codes = text, []

        def stash(s):
            codes.append(s)
            return f"\x00{len(codes) - 1}\x00"

        out = re.sub(r"`([^`]+)`", lambda m: stash("<code>" + html.escape(m.group(1)) + "</code>"), out)
        out = re.sub(r"<(/?[a-zA-Z][^>]*)>", lambda m: stash(self.fix_html_paths("<" + m.group(1) + ">")), out)
        out = html.escape(out, quote=False).replace("\\|", "|")

        def img(m):
            url, _ = self.resolve(html.unescape(m.group(2)))
            return stash(f'<img alt="{m.group(1)}" src="{html.escape(url, quote=True)}">')

        def link(m):
            url, ext = self.resolve(html.unescape(m.group(2)))
            attr = ' target="_blank" rel="noopener"' if ext and url.startswith("http") else ""
            return f'<a href="{html.escape(url, quote=True)}"{attr}>{m.group(1)}</a>'

        out = re.sub(r"!\[([^\]]*)\]\(([^)\s]+)\)", img, out)
        out = re.sub(r"\[([^\]]+)\]\(([^)\s]+)\)", link, out)
        out = re.sub(r"(?<![\"=])(https?://[^\s<]+[^\s<.,;:)])", r'<a href="\1" target="_blank" rel="noopener">\1</a>', out)
        out = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", out)
        out = re.sub(r"(?<![\w*])_(.+?)_(?![\w*])", r"<em>\1</em>", out)
        out = re.sub(r"(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])", r"<em>\1</em>", out)
        while "\x00" in out:
            out = re.sub(r"\x00(\d+)\x00", lambda m: codes[int(m.group(1))], out)
        return out

    def heading(self, level, text):
        base = slug(text) or "section"
        n = self.seen.get(base, 0)
        self.seen[base] = n + 1
        hid = base if n == 0 else f"{base}-{n}"
        full = f"{self.id}--{hid}"
        if level <= 3:
            self.headings.append((level, re.sub(r"<[^>]+>", "", self.inline(text)), full))
        return f'<h{level} id="{full}"><a class="anchor" href="#{full}">#</a>{self.inline(text)}</h{level}>'

    # ---------- blocks ----------
    def render(self, text):
        lines = text.replace("\r\n", "\n").split("\n")
        return self.blocks(lines)

    def blocks(self, lines):
        out, i = [], 0
        while i < len(lines):
            line = lines[i]
            s = line.strip()
            if not s:
                i += 1
                continue
            m = re.match(r"^(\s*)(```+|~~~+)\s*(\S*)", line)
            if m:
                fence, lang, body = m.group(2), m.group(3), []
                i += 1
                while i < len(lines) and not lines[i].strip().startswith(fence):
                    body.append(lines[i][len(m.group(1)):] if lines[i].startswith(m.group(1)) else lines[i])
                    i += 1
                i += 1
                cls = f' class="lang-{html.escape(lang)}"' if lang else ""
                out.append(f"<pre><code{cls}>{html.escape(chr(10).join(body))}</code></pre>")
                continue
            m = re.match(r"^(#{1,6})\s+(.*?)\s*#*$", s)
            if m:
                out.append(self.heading(len(m.group(1)), m.group(2)))
                i += 1
                continue
            if re.match(r"^(-{3,}|\*{3,}|_{3,})$", s):
                out.append("<hr>")
                i += 1
                continue
            if s.startswith("|") and i + 1 < len(lines) and re.match(r"^\s*\|?[\s:|-]+\|?\s*$", lines[i + 1]) and "-" in lines[i + 1]:
                rows = []
                while i < len(lines) and lines[i].strip().startswith("|"):
                    rows.append(lines[i].strip())
                    i += 1
                out.append(self.table(rows))
                continue
            if s.startswith(">"):
                quote = []
                while i < len(lines) and lines[i].strip().startswith(">"):
                    quote.append(re.sub(r"^\s*>\s?", "", lines[i]))
                    i += 1
                out.append("<blockquote>" + self.blocks(quote) + "</blockquote>")
                continue
            if re.match(r"^\s*([-*+]|\d+[.)])\s+", line):
                i = self.list_block(lines, i, out)
                continue
            if s.startswith("<") and not s.startswith("<a ") or s.startswith("<a id="):
                raw = []
                while i < len(lines) and lines[i].strip():
                    raw.append(lines[i])
                    i += 1
                out.append(self.fix_html_paths("\n".join(raw)))
                continue
            para = []
            while i < len(lines) and lines[i].strip() and not re.match(r"^\s*(#{1,6}\s|```|~~~|\||>|([-*+]|\d+[.)])\s+)", lines[i]):
                para.append(lines[i].strip())
                i += 1
            if not para:  # safety: unknown line kind
                para, i = [s], i + 1
            out.append("<p>" + self.inline(" ".join(para)) + "</p>")
        return "\n".join(out)

    def list_block(self, lines, i, out):
        first = re.match(r"^(\s*)([-*+]|\d+[.)])\s+", lines[i])
        indent = len(first.group(1))
        ordered = first.group(2)[0].isdigit()
        items = []
        while i < len(lines):
            line = lines[i]
            m = re.match(r"^(\s*)([-*+]|\d+[.)])\s+(.*)$", line)
            if m and len(m.group(1)) == indent and (m.group(2)[0].isdigit()) == ordered:
                items.append([m.group(3)])
                content_indent = len(line) - len(m.group(3))
                i += 1
                while i < len(lines):
                    nxt = lines[i]
                    if not nxt.strip():
                        # blank: continue only if next non-blank is indented under this item
                        j = i
                        while j < len(lines) and not lines[j].strip():
                            j += 1
                        if j < len(lines) and len(lines[j]) - len(lines[j].lstrip()) > indent:
                            items[-1].extend([""] * (j - i))
                            i = j
                            continue
                        break
                    lead = len(nxt) - len(nxt.lstrip())
                    if lead <= indent and re.match(r"^\s*([-*+]|\d+[.)])\s+", nxt):
                        break
                    if lead <= indent and not items[-1][-1].strip() == "" and re.match(r"^\s*(#|\||```)", nxt) and lead == 0:
                        break
                    items[-1].append(nxt[min(lead, content_indent):])
                    i += 1
                continue
            break
        tag = "ol" if ordered else "ul"
        html_items = []
        for item in items:
            head = item[0]
            check = re.match(r"^\[( |x|X)\]\s+(.*)$", head)
            prefix = ""
            if check:
                prefix = '<input type="checkbox" disabled%s> ' % (" checked" if check.group(1).lower() == "x" else "")
                head = check.group(2)
            rest = item[1:]
            if rest and any(r.strip() for r in rest):
                body = self.blocks([head] + rest)
                body = re.sub(r"^<p>(.*?)</p>", r"\1", body, count=1, flags=re.S)
            else:
                body = self.inline(head)
            html_items.append(f"<li>{prefix}{body}</li>")
        out.append(f"<{tag}>" + "".join(html_items) + f"</{tag}>")
        return i

    def table(self, rows):
        def cells(row):
            row = row.strip().strip("|")
            return [c.strip() for c in re.split(r"(?<!\\)\|", row)]
        head, align_row, body = cells(rows[0]), cells(rows[1]), [cells(r) for r in rows[2:]]
        aligns = []
        for a in align_row:
            aligns.append("center" if a.startswith(":") and a.endswith(":") else "right" if a.endswith(":") else "")

        def td(tag, c, k):
            style = f' style="text-align:{aligns[k]}"' if k < len(aligns) and aligns[k] else ""
            return f"<{tag}{style}>{self.inline(c)}</{tag}>"
        h = "".join(td("th", c, k) for k, c in enumerate(head))
        b = "".join("<tr>" + "".join(td("td", c, k) for k, c in enumerate(r)) + "</tr>" for r in body)
        return f'<div class="tw"><table><thead><tr>{h}</tr></thead><tbody>{b}</tbody></table></div>'


def title_of(text, path):
    m = re.search(r"^#\s+(.+)$", text, re.M)
    if not m:
        return os.path.basename(path)
    t = re.sub(r"<[^>]+>", "", m.group(1)).strip()
    return re.sub(r"[`*]", "", t)


def main():
    order = [(g, p) for g, p in ORDER if os.path.exists(os.path.join(ROOT, p))]
    logs_dir = os.path.join(ROOT, "docs", "logs")
    if os.path.isdir(logs_dir):
        for f in sorted(os.listdir(logs_dir), reverse=True):
            if f.endswith(".md"):
                order.append(("Logs", "docs/logs/" + f))
    known = {p for _, p in order}

    nav, sections, words_total = [], [], 0
    current_group = None
    for group, path in order:
        with open(os.path.join(ROOT, path), encoding="utf-8") as fh:
            text = fh.read()
        r = Renderer(path, known)
        body = r.render(text) if text.strip() else '<p class="empty">Empty.</p>'
        prose = re.sub(r"```.*?```", "", text, flags=re.S)
        words = len(re.sub(r"[|`*#>-]+", " ", prose).split())
        words_total += words
        minutes = max(1, round(words / 230))
        t = title_of(text, path)
        if group != current_group:
            nav.append(f'<div class="group">{html.escape(group)}</div>')
            current_group = group
        sub = "".join(
            f'<a class="h{lvl}" href="#{hid}">{txt}</a>' for lvl, txt, hid in r.headings[1:] if lvl == 2
        )
        nav.append(
            f'<div class="item" data-doc="{r.id}"><a class="doc" href="#{r.id}">{html.escape(t)}</a>'
            f'<div class="sub">{sub}</div></div>'
        )
        sections.append(
            f'<section class="doc" id="{r.id}" data-title="{html.escape(t, quote=True)}">'
            f'<div class="meta"><span class="path">{html.escape(path)}</span>'
            f'<span>{minutes} min · {words} words</span></div>{body}</section>'
        )

    page = TEMPLATE.replace("{{NAV}}", "\n".join(nav)).replace("{{DOCS}}", "\n".join(sections))
    page = page.replace("{{COUNT}}", str(len(order))).replace("{{MIN}}", str(round(words_total / 230)))
    with open(OUT, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(page)
    print(f"Wrote {os.path.relpath(OUT, ROOT)}: {len(order)} docs, ~{round(words_total / 230)} min reading")


TEMPLATE = r"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>WAYD docs</title>
<style>
:root{--bg:#fbfaf7;--fg:#1d1c1a;--muted:#6b6862;--line:#e6e2da;--side:#f3f0ea;--code:#f0ede6;--accent:#2f6f5e;--mark:#fff1a8}
@media (prefers-color-scheme:dark){:root{--bg:#161615;--fg:#e8e6e1;--muted:#9a968e;--line:#2d2c29;--side:#1c1c1a;--code:#232320;--accent:#7cc4ae;--mark:#5a4d12}}
*{box-sizing:border-box}
html{scroll-padding-top:16px}
body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.6 -apple-system,"Segoe UI","PingFang SC","Microsoft YaHei UI","Noto Sans SC",sans-serif}
aside{position:fixed;inset:0 auto 0 0;width:290px;background:var(--side);border-right:1px solid var(--line);overflow:auto;padding:18px 14px 40px}
aside h1{font-size:17px;margin:0 0 2px}
aside .stats{color:var(--muted);font-size:12px;margin-bottom:12px}
#q{width:100%;padding:7px 10px;border:1px solid var(--line);border-radius:8px;background:var(--bg);color:var(--fg);font:inherit;font-size:14px;margin-bottom:10px}
.group{font-size:11px;text-transform:uppercase;letter-spacing:.08em;color:var(--muted);margin:16px 6px 4px}
.item a{display:block;text-decoration:none;color:var(--fg);border-radius:6px}
.item a.doc{padding:4px 8px;font-size:14px}
.item a.doc:hover,.item.active>a.doc{background:var(--line)}
.item .sub{display:none;margin:2px 0 6px 10px;border-left:1px solid var(--line)}
.item.active .sub{display:block}
.item .sub a{font-size:12.5px;color:var(--muted);padding:2px 10px}
.item .sub a:hover{color:var(--fg)}
.item.hidden{display:none}
main{margin-left:290px;padding:24px 48px 120px;max-width:1020px}
section.doc{border-bottom:1px solid var(--line);padding:24px 0 40px}
.meta{display:flex;justify-content:space-between;color:var(--muted);font-size:12px;font-family:ui-monospace,Consolas,monospace}
h1,h2,h3,h4{line-height:1.3;position:relative}
h1{font-size:28px;margin:10px 0 14px}
h2{font-size:21px;margin:30px 0 10px;padding-top:4px}
h3{font-size:17px;margin:22px 0 8px}
h4{font-size:15px;margin:18px 0 6px}
.anchor{position:absolute;left:-18px;color:var(--muted);text-decoration:none;opacity:0}
h1:hover .anchor,h2:hover .anchor,h3:hover .anchor,h4:hover .anchor{opacity:1}
a{color:var(--accent)}
code{font:13.5px ui-monospace,"Cascadia Code",Consolas,monospace;background:var(--code);padding:1px 5px;border-radius:4px}
pre{background:var(--code);padding:12px 14px;border-radius:8px;overflow:auto;line-height:1.45}
pre code{background:none;padding:0;font-size:13px}
.tw{overflow-x:auto;margin:12px 0}
table{border-collapse:collapse;font-size:14px;width:100%}
th,td{border:1px solid var(--line);padding:6px 9px;vertical-align:top;text-align:left}
th{background:var(--side)}
blockquote{margin:12px 0;padding:4px 14px;border-left:3px solid var(--accent);color:var(--muted)}
img{max-width:100%}
li{margin:3px 0}
li>ul,li>ol{margin:4px 0}
.empty{color:var(--muted);font-style:italic}
mark{background:var(--mark);color:inherit}
#menu{display:none}
@media (max-width:860px){aside{transform:translateX(-100%);transition:transform .2s;z-index:5;width:82%}
aside.open{transform:none}main{margin:0;padding:16px 18px 100px}
#menu{display:block;position:fixed;right:14px;bottom:14px;z-index:6;border:0;border-radius:24px;padding:10px 16px;background:var(--accent);color:var(--bg);font:inherit}}
@media print{aside,#menu{display:none}main{margin:0;max-width:none}section.doc{break-after:page}}
</style>
</head>
<body>
<aside id="side">
<h1>WAYD docs</h1>
<div class="stats">{{COUNT}} docs · ~{{MIN}} min total</div>
<input id="q" type="search" placeholder="Filter docs… ( / )" autocomplete="off">
<nav>
{{NAV}}
</nav>
</aside>
<main id="main">
{{DOCS}}
</main>
<button id="menu" onclick="document.getElementById('side').classList.toggle('open')">Contents</button>
<script>
(() => {
  const items = [...document.querySelectorAll('.item')];
  const secs = [...document.querySelectorAll('section.doc')];
  const byId = Object.fromEntries(items.map(i => [i.dataset.doc, i]));
  let active = null;
  const setActive = id => {
    if (active === id) return;
    if (active && byId[active]) byId[active].classList.remove('active');
    active = id;
    const it = byId[id];
    if (it) { it.classList.add('active'); it.scrollIntoView({block: 'nearest'}); }
  };
  const io = new IntersectionObserver(es => {
    const vis = es.filter(e => e.isIntersecting).sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top);
    if (vis.length) setActive(vis[0].target.id);
  }, {rootMargin: '0px 0px -70% 0px'});
  secs.forEach(s => io.observe(s));
  const q = document.getElementById('q');
  q.addEventListener('input', () => {
    const t = q.value.trim().toLowerCase();
    secs.forEach(s => {
      const hit = !t || s.textContent.toLowerCase().includes(t);
      s.style.display = hit ? '' : 'none';
      if (byId[s.id]) byId[s.id].classList.toggle('hidden', !hit);
    });
  });
  document.addEventListener('keydown', e => {
    if (e.key === '/' && document.activeElement !== q) { e.preventDefault(); q.focus(); }
    if (e.key === 'Escape') { q.value = ''; q.dispatchEvent(new Event('input')); q.blur(); }
  });
  document.querySelectorAll('aside a').forEach(a => a.addEventListener('click', () => document.getElementById('side').classList.remove('open')));
})();
</script>
</body>
</html>
"""

if __name__ == "__main__":
    sys.exit(main())
