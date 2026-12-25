package app.readingroom.reader

import app.readingroom.ui.theme.Tokens

/**
 * The reading page shown in a WebView: the web app's `.reading` / `.prose` styles, driven by the
 * same theme tokens and text size as the rest of the app. Used for stored items, Substack
 * articles and the reader view, so all of them look alike.
 */
object ArticleHtml {
    const val BASE_URL = "https://reading-room.invalid/"

    fun esc(s: String): String = buildString(s.length + 16) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(c)
        }
    }

    fun page(
        t: Tokens,
        fontSize: Int,
        kicker: String,
        title: String,
        meta: String,
        bodyHtml: String,
        note: String = "",
        footer: String = "",
        lang: String = "en",
    ): String {
        val noteHtml = if (note.isNotEmpty()) "<p class=\"note\">${esc(note)}</p>" else ""
        val metaHtml = if (meta.isNotEmpty()) "<div class=\"meta\">${esc(meta)}</div>" else ""
        val footerHtml = if (footer.isNotEmpty()) "<footer class=\"end\"><span class=\"mark\">&middot; &middot; &middot;</span>${esc(footer)}</footer>" else ""
        return """<!DOCTYPE html><html lang="${esc(lang)}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="${if (t.dark) "dark" else "light"}">
<style>${css(t, fontSize)}</style></head><body><main>
$noteHtml<header class="head"><div class="kicker">${esc(kicker)}</div><h1>${esc(title)}</h1>$metaHtml</header>
<div class="prose">$bodyHtml</div>
$footerHtml</main></body></html>"""
    }

    fun css(t: Tokens, fontSize: Int): String = """
:root{--bg:${t.hex(t.bg)};--fg:${t.hex(t.fg)};--muted:${t.hex(t.muted)};--rule:${t.hex(t.rule)};--card:${t.hex(t.card)};--accent:${t.hex(t.accent)}}
*{box-sizing:border-box}
html{font-size:${fontSize}px;-webkit-text-size-adjust:100%}
body{margin:0;background:var(--bg);color:var(--fg);font-family:Charter,"Iowan Old Style","Palatino Linotype","Book Antiqua",Georgia,"Noto Serif","Noto Serif Bengali",serif;line-height:1.7;text-rendering:optimizeLegibility}
::selection{background:var(--accent);color:var(--bg)}
a{color:var(--accent);text-underline-offset:.18em;text-decoration-thickness:1px}
main{max-width:38rem;margin:0 auto;padding:1.4rem 1.1rem 3rem}
.head{margin-bottom:1.8rem;padding-bottom:1.2rem;border-bottom:1px solid var(--rule)}
.kicker{font:700 .72rem system-ui,sans-serif;letter-spacing:.16em;text-transform:uppercase;color:var(--accent);margin-bottom:.7rem}
h1{font-size:clamp(1.7rem,7vw,2.4rem);line-height:1.12;letter-spacing:-.015em;margin:0 0 .8rem;font-weight:800;overflow-wrap:break-word}
.meta{font:500 .8rem system-ui,sans-serif;color:var(--muted);letter-spacing:.02em}
.prose{hyphens:auto;overflow-wrap:break-word}
.prose p{margin:0 0 1.15em}
.prose .lede{font-size:1.1em;line-height:1.65}
.prose .lede::first-line{font-variant:small-caps;letter-spacing:.04em;font-weight:600}
.prose h2,.prose h3,.prose h4,.prose h5,.prose h6{line-height:1.25;margin:2em 0 .6em}
.prose h2{font-size:1.5rem;font-weight:800}.prose h3{font-size:1.2rem;font-weight:700}
.prose h4,.prose h5,.prose h6{font-size:1rem;text-transform:uppercase;letter-spacing:.08em;color:var(--muted)}
.prose blockquote{margin:1.6em 0;padding:.1em 0 .1em 1.1em;border-left:3px solid var(--accent);font-style:italic;color:var(--muted)}
.prose blockquote p:last-child{margin-bottom:0}
.prose hr{border:0;text-align:center;margin:2.4em 0}
.prose hr::after{content:"\00b7  \00b7  \00b7";letter-spacing:.5em;color:var(--muted)}
.prose figure{margin:1.8em 0}.prose figure img{display:block;margin:0 auto}
.prose img{max-width:100%;height:auto;border-radius:.4rem}
.prose figcaption{margin-top:.6em;text-align:center;font:.78rem/1.5 system-ui,sans-serif;color:var(--muted)}
.prose ul,.prose ol{padding-left:1.4em;margin:0 0 1.15em}.prose li{margin:.3em 0}
.prose code{font:.85em ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;background:var(--card);padding:.1em .35em;border-radius:.3rem}
.prose pre{background:var(--card);border:1px solid var(--rule);border-radius:.6rem;padding:.9rem 1rem;overflow:auto;line-height:1.5}
.prose pre code{background:none;padding:0}
.prose table{display:block;overflow-x:auto;border-collapse:collapse;margin:1.4em 0;font-size:.9em}
.prose th,.prose td{border:1px solid var(--rule);padding:.4em .7em;text-align:left}
.prose tr:nth-child(even) td{background:var(--card)}
.blocked-link{text-decoration:underline dotted;text-underline-offset:.18em}
.note{font:.85rem system-ui,sans-serif;color:var(--muted);border-left:3px solid var(--rule);padding-left:.8rem;margin:0 0 1.6rem}
.empty{color:var(--muted);font-style:italic}
.end{margin:2.4rem 0 1rem;padding-top:1.4rem;text-align:center;font:500 .78rem system-ui,sans-serif;color:var(--muted);letter-spacing:.04em}
.end .mark{display:block;margin-bottom:.8rem;letter-spacing:.5em;color:var(--accent)}
"""
}
