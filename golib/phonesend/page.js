// Send to TV Router. The page is plain http, so
// the config is sealed on this phone before it is sent: NaCl box
// (tweetnacl-js, X25519 + XSalsa20-Poly1305) to the TV's session key from
// the QR code's #k= part, which browsers never send over the network.
// Only the sealed blob is posted; the inputs have no names, so the page
// without this script posts nothing readable. Nothing here uses innerHTML;
// text from files or the server is only ever set with textContent.
(function () {
  'use strict';
  var $ = function (id) {
    return document.getElementById(id);
  };
  var app = $('app');
  var form = $('form');
  if (!app || !form || !window.fetch || !window.FormData) return;

  function b64urlToBytes(s) {
    s = s.replace(/-/g, '+').replace(/_/g, '/');
    while (s.length % 4) s += '=';
    var bin = atob(s),
      out = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }
  function bytesToB64(b) {
    var bin = '';
    for (var i = 0; i < b.length; i += 0x8000) bin += String.fromCharCode.apply(null, b.subarray(i, i + 0x8000));
    return btoa(bin);
  }
  // The TV's key: from the QR code (#k=…), else from the page (typed
  // address). If both are there they must agree: a page whose key was
  // swapped on the way is refused.
  var pageKey = app.getAttribute('data-key') || '';
  var m = /(?:^#|&)k=([A-Za-z0-9_-]{43})(?:&|$)/.exec(location.hash);
  var hashKey = m ? m[1] : '';
  var tvKey = null;
  var keyProblem = '';
  try {
    if (!window.nacl || !window.crypto || !crypto.getRandomValues)
      keyProblem = 'This browser can\u2019t encrypt the file. Update it, or try another browser.';
    else if (hashKey && pageKey && hashKey !== pageKey)
      keyProblem =
        'This page doesn\u2019t match the code on the TV, so it may have been changed on the way. Don\u2019t send anything; scan the code on the TV again.';
    else tvKey = b64urlToBytes(hashKey || pageKey);
    if (tvKey && tvKey.length !== 32) {
      tvKey = null;
      keyProblem = 'The address is incomplete. Scan the code on the TV again.';
    }
  } catch (e) {
    tvKey = null;
    keyProblem = 'The address is incomplete. Scan the code on the TV again.';
  }

  var MAX = 65536;
  var CODES = (
    'AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ ' +
    'CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB ' +
    'GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH ' +
    'KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX ' +
    'MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE ' +
    'SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC ' +
    'VE VG VI VN VU WF WS YE YT ZA ZM ZW'
  ).split(' ');
  var known = (app.getAttribute('data-known') || '').split(',').filter(function (c) {
    return /^[A-Z]{2}$/.test(c);
  });

  var names = null;
  try {
    names = new Intl.DisplayNames([navigator.language || 'en', 'en'], { type: 'region' });
  } catch (e) {
    names = null;
  }
  function nameOf(c) {
    try {
      var n = names && names.of(c);
      return n && n !== c ? n : c;
    } catch (e) {
      return c;
    }
  }

  // ---- Country: a picker instead of the plain two-letter box ----
  var ccBox = $('cc');
  var sel = document.createElement('select');
  sel.id = 'cc';
  sel.required = true;
  function opt(parent, value, text) {
    var o = document.createElement('option');
    o.value = value;
    o.textContent = text;
    parent.appendChild(o);
  }
  opt(sel, '', 'Choose a country');
  if (known.length) {
    var g = document.createElement('optgroup');
    g.label = 'Already on your TV (sending replaces it)';
    known.forEach(function (c) {
      opt(g, c, nameOf(c) + ' (' + c + ')');
    });
    sel.appendChild(g);
  }
  var all = document.createElement('optgroup');
  all.label = 'All countries';
  CODES.filter(function (c) {
    return known.indexOf(c) < 0;
  })
    .map(function (c) {
      return [nameOf(c), c];
    })
    .sort(function (a, b) {
      return a[0].localeCompare(b[0]);
    })
    .forEach(function (p) {
      opt(all, p[1], p[0] + ' (' + p[1] + ')');
    });
  sel.appendChild(all);
  ccBox.parentNode.replaceChild(sel, ccBox);
  var ccHint = $('cc-hint');
  var userPicked = false;
  sel.addEventListener('change', function () {
    userPicked = true;
    showCountryHint(false);
  });
  function showCountryHint(guessed) {
    var c = sel.value;
    if (!c) {
      ccHint.textContent = '';
      ccHint.className = 'hint';
      return;
    }
    var t = guessed ? 'Guessed from the file name. Check it. ' : '';
    if (known.indexOf(c) >= 0) t += 'Your TV already has ' + nameOf(c) + '; this replaces it.';
    ccHint.textContent = t;
    ccHint.className = 'hint';
  }

  // ---- The file (or pasted text): checked here first, again on the TV ----
  var file = $('file');
  var text = $('text');
  var drop = $('drop');
  var fileTitle = $('file-title');
  var fileSub = $('file-sub');
  var fileOk = false;
  var configText = '';

  function looksLikeConfig(t) {
    return /^\s*\[Interface\]\s*$/im.test(t) && /^\s*PrivateKey\s*=/im.test(t) && /^\s*\[Peer\]\s*$/im.test(t);
  }
  function endpointOf(t) {
    var m = t.match(/^\s*Endpoint\s*=\s*(\S+)/im);
    return m ? m[1] : '';
  }
  // A two-letter upper-case part of the file name that is a country code,
  // e.g. "IN" in "tv-IN-12.conf". Lower-case parts are ignored ("my", "tv"
  // and "de" are country codes too), and only a single clear match is used.
  function guessCountry(name) {
    var found = name
      .replace(/\.conf$/i, '')
      .split(/[^A-Za-z]+/)
      .filter(function (p) {
        return /^[A-Z]{2}$/.test(p) && (CODES.indexOf(p) >= 0 || known.indexOf(p) >= 0);
      })
      .filter(function (v, i, a) {
        return a.indexOf(v) === i;
      });
    return found.length === 1 ? found[0] : '';
  }
  function setFileState(ok, title, sub) {
    fileOk = ok;
    drop.className = 'drop' + (ok ? ' has' : title ? ' bad' : '');
    fileTitle.textContent = title || 'Choose the .conf file';
    fileSub.textContent = sub || 'From Files or Downloads';
  }
  function inspect(t, fileName) {
    configText = '';
    if (!looksLikeConfig(t)) {
      setFileState(
        false,
        fileName || 'Pasted text',
        'This doesn’t look like a WireGuard config. It needs [Interface], PrivateKey and [Peer].'
      );
      return;
    }
    configText = t;
    var ep = endpointOf(t);
    setFileState(true, fileName || 'Pasted config', ep ? 'Server ' + ep : 'WireGuard config');
    if (!userPicked) {
      var g = fileName ? guessCountry(fileName) : '';
      sel.value = g;
      showCountryHint(!!g);
    }
  }
  file.addEventListener('change', function () {
    var f = file.files && file.files[0];
    if (!f) {
      configText = '';
      setFileState(false, '', '');
      return;
    }
    if (f.size > MAX) {
      configText = '';
      setFileState(false, f.name, 'Too large to be a WireGuard config.');
      return;
    }
    text.value = '';
    var rd = new FileReader();
    rd.onload = function () {
      inspect(String(rd.result || ''), f.name);
    };
    rd.onerror = function () {
      setFileState(false, f.name, 'Couldn’t read this file. Try pasting it instead.');
    };
    rd.readAsText(f);
  });
  text.addEventListener('input', function () {
    if (file.value) file.value = '';
    if (!text.value.trim()) {
      configText = '';
      setFileState(false, '', '');
      return;
    }
    if (text.value.length > MAX) {
      configText = '';
      setFileState(false, 'Pasted text', 'Too long to be a WireGuard config.');
      return;
    }
    inspect(text.value, '');
  });

  if (keyProblem) {
    var fe = $('form-err');
    fe.textContent = keyProblem;
    fe.hidden = false;
  }

  // ---- Sending, then waiting for Import on the TV ----
  var send = $('send');
  var formView = $('form-view');
  var resultView = $('result');
  var resIcon = $('res-icon');
  var resTitle = $('res-title');
  var resText = $('res-text');
  var resMore = $('res-more');
  var again = $('again');
  var formErr = $('form-err');
  var ICONS = {
    wait: null,
    ok: 'M5 13l4 4L19 7',
    err: 'M6 6l12 12M18 6L6 18'
  };
  function setIcon(kind) {
    while (resIcon.firstChild) resIcon.removeChild(resIcon.firstChild);
    if (kind === 'wait') {
      var s = document.createElement('div');
      s.className = 'spin';
      resIcon.appendChild(s);
      return;
    }
    var ns = 'http://www.w3.org/2000/svg';
    var svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2.5');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('aria-hidden', 'true');
    var p = document.createElementNS(ns, 'path');
    p.setAttribute('d', ICONS[kind]);
    svg.appendChild(p);
    resIcon.appendChild(svg);
  }
  function showResult(kind, title, body, more, canAgain) {
    formView.hidden = true;
    resultView.hidden = false;
    resultView.className = 'card result' + (kind === 'ok' ? ' ok' : kind === 'err' ? ' err' : '');
    setIcon(kind);
    resTitle.textContent = title;
    resText.textContent = body || '';
    resMore.textContent = more || '';
    again.hidden = !canAgain;
    resTitle.focus();
  }
  function formError(msg) {
    formErr.textContent = msg;
    formErr.hidden = !msg;
    if (msg) formErr.scrollIntoView({ block: 'center', behavior: 'smooth' });
  }
  function busy(on) {
    send.disabled = on;
    send.textContent = on ? 'Sending…' : 'Send to TV';
  }

  var closedText =
    'The TV stopped receiving: Send from phone was closed or its time ran out. Open it again on the TV to send more.';

  form.addEventListener('submit', function (e) {
    e.preventDefault();
    formError('');
    if (!tvKey) {
      formError(keyProblem);
      return;
    }
    if (!fileOk || !configText) {
      formError('Choose the WireGuard .conf file, or paste its contents.');
      return;
    }
    if (!sel.value) {
      formError('Choose the country this file is for.');
      sel.focus();
      return;
    }
    busy(true);
    var country = sel.value;
    var body = new FormData();
    try {
      var eph = nacl.box.keyPair();
      var nonce = nacl.randomBytes(24);
      var msg = new TextEncoder().encode(JSON.stringify({ country: country, config: configText }));
      var boxed = nacl.box(msg, nonce, tvKey, eph.secretKey);
      var sealed = new Uint8Array(32 + 24 + boxed.length);
      sealed.set(eph.publicKey, 0);
      sealed.set(nonce, 32);
      sealed.set(boxed, 56);
      body.append('sealed', bytesToB64(sealed));
    } catch (err) {
      busy(false);
      formError('This browser couldn\u2019t encrypt the file. Update it, or try another browser.');
      return;
    }
    fetch(location.pathname, {
      method: 'POST',
      body: body,
      headers: { Accept: 'application/json' },
      credentials: 'same-origin',
      cache: 'no-store'
    })
      .then(function (r) {
        return r
          .json()
          .catch(function () {
            return {};
          })
          .then(function (j) {
            return { r: r, j: j };
          });
      })
      .then(
        function (x) {
          busy(false);
          if (!x.r.ok || !x.j.ok) {
            if (x.r.status === 410) {
              showResult('err', 'Send from phone is closed', closedText, '', false);
              return;
            }
            formError(x.j.message || 'The TV refused the file (error ' + x.r.status + ').');
            return;
          }
          showResult(
            'wait',
            'Now look at your TV',
            'Choose Import on the TV to add ' + nameOf(country) + '.',
            'Nothing is saved until you do.',
            false
          );
          poll(x.j.id, country);
        },
        function () {
          busy(false);
          formError(
            'Couldn’t reach the TV. Check that Send from phone is still open on the TV and that this phone is on the same Wi-Fi.'
          );
        }
      );
  });

  function poll(id, country) {
    var stopAt = Date.now() + 20 * 60 * 1000;
    var misses = 0;
    function tick() {
      if (Date.now() > stopAt) {
        showResult(
          'err',
          'Still waiting for the TV',
          'Answer the question on the TV, then send again if needed.',
          '',
          true
        );
        return;
      }
      fetch(location.pathname + '/status?id=' + encodeURIComponent(id), {
        headers: { Accept: 'application/json' },
        credentials: 'same-origin',
        cache: 'no-store'
      })
        .then(function (r) {
          if (r.status === 410) throw new Error('closed');
          return r.json();
        })
        .then(function (j) {
          misses = 0;
          if (j.state === 'imported') {
            showResult(
              'ok',
              nameOf(country) + ' added to your TV',
              j.message || '',
              'Now delete the .conf file from this phone: it contains the key to your WireGuard connection.',
              true
            );
          } else if (j.state === 'declined') {
            showResult('err', 'Not imported', 'Don’t import was chosen on the TV.', '', true);
          } else if (j.state === 'failed') {
            showResult('err', 'The TV couldn’t import it', j.message || '', '', true);
          } else {
            setTimeout(tick, 1500);
          }
        })
        .catch(function () {
          // A few misses can be Wi-Fi hiccups; after that the TV has closed.
          if (++misses >= 3) {
            showResult('err', 'Send from phone is closed', closedText, '', false);
            return;
          }
          setTimeout(tick, 2000);
        });
    }
    setTimeout(tick, 1200);
  }

  again.addEventListener('click', function () {
    form.reset();
    configText = '';
    userPicked = false;
    setFileState(false, '', '');
    showCountryHint(false);
    resultView.hidden = true;
    formView.hidden = false;
    window.scrollTo(0, 0);
  });
})();
