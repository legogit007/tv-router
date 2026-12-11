package phonesend

import (
	"crypto/sha256"
	_ "embed"
	"encoding/base64"
	"html/template"
)

// The phone page's style and scripts are fixed files, embedded at build
// time and allowed by the Content-Security-Policy through their SHA-256
// hashes only: no other script or style can run on the page.
//
// tweetnacl-1.0.3.min.js is tweetnacl-js 1.0.3 (public domain, see
// tweetnacl-LICENSE) exactly as published on npm (tarball sha512
// 6rt+RN7aOi1nGMyC4Xa5DdYiukl2UWCbcJft7YhxReBGQD7OAM8Pbxw6YMo4r2diNEA8FEmu32YOn9rhaiE5yw==,
// checked 2026-12-01). The page needs it because WebCrypto (crypto.subtle)
// only exists on https pages; crypto.getRandomValues, which tweetnacl
// uses, works on http too.

//go:embed page.css
var pageCSS string

//go:embed page.js
var pageJS string

//go:embed tweetnacl-1.0.3.min.js
var naclJS string

func cspHash(s string) string {
	sum := sha256.Sum256([]byte(s))
	return "'sha256-" + base64.StdEncoding.EncodeToString(sum[:]) + "'"
}

var csp = "default-src 'none'; style-src " + cspHash(pageCSS) + "; script-src " + cspHash(naclJS) + " " + cspHash(pageJS) +
	"; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"

// referrerPolicy: "same-origin", not "no-referrer". With no-referrer,
// browsers send "Origin: null" on POSTs (Fetch standard, "append a request
// Origin header"), which the Origin check refuses. same-origin still sends
// nothing to other sites, so the code in the address never leaves this page.
const referrerPolicy = "same-origin"

const tvIcon = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="2.5" y="4" width="19" height="13" rx="2"/><path d="M8 21h8M12 17v4"/></svg>`

const fileIcon = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5M12 18v-6M9 15l3-3 3 3"/></svg>`

var page = template.Must(template.New("p").Parse(`<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="` + referrerPolicy + `"><meta name="color-scheme" content="light dark">
<title>{{if .Backup}}Back up TV Router{{else}}Send to TV Router{{end}}</title><style>{{.CSS}}</style></head><body>
<main id="app" data-known="{{.Known}}" data-key="{{.Key}}"{{if .Backup}} data-mode="backup"{{end}}>
{{if .Backup}}<header class="top"><div class="logo">` + tvIcon + `</div>
<div><h1>Back up TV Router</h1><p class="sub">Keep your countries and settings safe on this phone</p></div></header>
{{if .Msg}}<p class="banner {{.Class}}" role="status">{{.Msg}}</p>{{end}}
{{if .Form}}<noscript><p class="banner err">This page needs JavaScript: it encrypts your passphrase on this phone before sending it to the TV.</p></noscript>
<div id="form-view">
<form id="backup-form" method="post" enctype="multipart/form-data">
<section class="card"><h2><span class="num">1</span>Make a backup</h2>
<p class="hint">The TV encrypts your WireGuard configs, apps and settings with a passphrase you choose here. Only that passphrase opens the file: write it down somewhere safe. Nobody can recover it.</p>
<label for="pass1">Passphrase (at least 15 characters)</label>
<input type="password" id="pass1" autocomplete="new-password" autocapitalize="off" spellcheck="false" minlength="15" maxlength="1024">
<label class="gap" for="pass2">Type it again</label>
<input type="password" id="pass2" autocomplete="new-password" autocapitalize="off" spellcheck="false" minlength="15" maxlength="1024">
<div class="row"><button class="btn ghost" id="suggest" type="button">Suggest one</button><button class="btn ghost" id="show" type="button">Show</button></div>
<p class="hint" id="pass-hint" aria-live="polite"></p>
<p class="banner err" id="backup-err" role="alert" hidden></p>
<button class="btn" id="make" type="submit">Make backup</button>
</section>
</form>
<form id="restore-form" method="post" enctype="multipart/form-data">
<section class="card"><h2><span class="num">2</span>Or restore a backup</h2>
<label class="drop" id="rdrop">` + fileIcon + `<div><b id="rfile-title">Choose the backup file</b><span id="rfile-sub">A .age file from TV Router</span></div>
<input id="rfile" type="file" accept=".age,application/octet-stream" aria-describedby="rfile-sub"></label>
<label class="gap" for="rpass">Its passphrase</label>
<input type="password" id="rpass" autocomplete="current-password" autocapitalize="off" spellcheck="false" maxlength="1024">
<p class="banner err" id="restore-err" role="alert" hidden></p>
<button class="btn gap" id="restore" type="submit">Send to TV</button>
<p class="hint">Restoring replaces the countries, apps and settings on the TV. Nothing changes until you choose <b>Restore</b> on the TV.</p>
</section>
</form>
</div>
<section class="card result" id="result" hidden aria-live="polite">
<div class="icon" id="res-icon"></div>
<h2 id="res-title" tabindex="-1"></h2>
<p class="code" id="res-code" hidden></p>
<p id="res-text"></p><p id="res-more"></p>
<a class="btn" id="download" hidden>Save the backup file</a>
<button class="btn ghost" id="again" type="button">Back</button>
</section>
<script>{{.Nacl}}</script><script>{{.JS}}</script>{{end}}
{{else}}<header class="top"><div class="logo">` + tvIcon + `</div>
<div><h1>Send to TV Router</h1><p class="sub">Add a country from this phone</p></div></header>
{{if .Msg}}<p class="banner {{.Class}}" role="status">{{.Msg}}</p>{{end}}
{{if .Form}}<noscript><p class="banner err">This page needs JavaScript: it encrypts the file on this phone before sending it to the TV.</p></noscript>
<div id="form-view">
<form id="form" method="post" enctype="multipart/form-data">
<section class="card"><h2><span class="num">1</span>WireGuard config file</h2>
<label class="drop" id="drop">` + fileIcon + `<div><b id="file-title">Choose the .conf file</b><span id="file-sub">From Files or Downloads</span></div>
<input id="file" type="file" accept=".conf,text/plain,application/octet-stream" aria-describedby="file-sub"></label>
<details><summary>Paste the text instead</summary>
<label class="vh" for="text">WireGuard config text</label>
<textarea id="text" autocomplete="off" autocorrect="off" autocapitalize="off" spellcheck="false" placeholder="[Interface]&#10;PrivateKey = …"></textarea></details>
</section>
<section class="card"><h2><span class="num">2</span>Country</h2>
<label for="cc">Which country is this file for?</label>
<input type="text" id="cc" required maxlength="2" pattern="[A-Za-z]{2}" autocapitalize="characters" autocomplete="off" placeholder="Two letters, e.g. IN">
<p class="hint" id="cc-hint" aria-live="polite"></p>
</section>
<p class="banner err" id="form-err" role="alert" hidden></p>
<button class="btn" id="send" type="submit">Send to TV</button>
</form>
<p class="note">Nothing is saved until you choose <b>Import</b> on the TV. Afterwards, delete the .conf file from this phone.</p>
</div>
<section class="card result" id="result" hidden aria-live="polite">
<div class="icon" id="res-icon"></div>
<h2 id="res-title" tabindex="-1"></h2>
<p id="res-text"></p><p id="res-more"></p>
<button class="btn ghost" id="again" type="button">Send another country</button>
</section>
<script>{{.Nacl}}</script><script>{{.JS}}</script>{{end}}{{end}}
</main></body></html>`))

type pageData struct {
	CSS        template.CSS
	JS, Nacl   template.JS
	Known, Key string
	Msg, Class string
	Form       bool
	Backup     bool // a backup session (backup.go)
}
