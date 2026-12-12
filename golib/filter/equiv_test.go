package filter

import (
	"net/netip"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
)

// The parser must give exactly what the reference (ref_list_test.go) gives:
// the same hashes, so Match decides every name the same way, and the same
// addresses, counts and errors.

func sameAsRef(t *testing.T, text string) {
	t.Helper()
	l, a, k, s, err := ParseListAddrsReader(strings.NewReader(text))
	rl, ra, rk, rs, rerr := refParseListAddrsReader(strings.NewReader(text))
	if (err == nil) != (rerr == nil) || (err != nil && err.Error() != rerr.Error()) {
		t.Fatalf("%q: error %v, reference %v", text, err, rerr)
	}
	if err != nil {
		return
	}
	if !slices.Equal(l.h, rl.h) || !slices.Equal(a, ra) || k != rk || s != rs {
		t.Fatalf("%q: %d entries %v kept %d skipped %d; reference %d entries %v kept %d skipped %d",
			text, l.Len(), a, k, s, rl.Len(), ra, rk, rs)
	}
}

// Several files read into one ListBuilder must equal the reference's
// per-file lists merged, as loadList used to build them.
func sameAsRefMerged(t *testing.T, texts ...string) {
	t.Helper()
	var b ListBuilder
	var addrs, raddrs []netip.Addr
	var ls []*List
	for _, text := range texts {
		as, _, err := b.Add(strings.NewReader(text))
		rl, ras, _, _, rerr := refParseListAddrsReader(strings.NewReader(text))
		if (err == nil) != (rerr == nil) {
			t.Fatalf("error %v, reference %v", err, rerr)
		}
		if err != nil {
			return
		}
		addrs, raddrs, ls = append(addrs, as...), append(raddrs, ras...), append(ls, rl)
	}
	if l, rl := b.List(), refMerge(ls...); !slices.Equal(l.h, rl.h) || !slices.Equal(addrs, raddrs) {
		t.Fatalf("merged: %d entries, %d addresses; reference %d, %d", l.Len(), len(addrs), rl.Len(), len(raddrs))
	}
}

var equivCases = []string{
	"", "\n", "   \n\t\n", "# comment\n! comment\n",
	"ads.example.com", "ADS.Example.COM\n", "ads.example.com.\n", "ads.example.com..\n", ".ads.example.com\n",
	"a..b.example\n", "a.b.example\r\nc.d.example\r\n", "dup.example\ndup.example\nDUP.example.\n",
	"xn--bcher-kva.example\n", "bücher.example\n", "ex\x00ample.com\n", "\xff.example\n",
	"*.wild.example\n", "*.*.wild.example\n", "*wild.example\n", "*.\n", "*.com\n",
	"||ads.example.net^\n", "||ads.example.net^$third-party\n", "||ads.example.net/path^\n", "||^\n", "||\n", "|ads.example^\n", "||*.x.example^\n",
	"0.0.0.0 a.example\n", "127.0.0.1\tb.example\n", ":: c.example\n", "::1 d.example\n", "1.2.3.4 e.example\n",
	"0.0.0.0 a.example b.example\n", "0.0.0.0\n", "0.0.0.0 localhost\n", "127.0.0.1 LocalHost.\n",
	"localhost\nlocalhost.localdomain\nLOCAL\nlocal.\n0.0.0.0\n",
	"a.example # trailing\n", "a.example#trailing\n", "  a.example  \n", " a.example \n",
	"a.example b.example\n", "\u0085a.example\n", "\x85a.example\n",
	"1.1.1.1\n", "1.1.1.1 # dns\n", "2606:4700:4700::1111\n", "::ffff:1.2.3.4\n", "fe80::1%eth0\n",
	"127.0.0.1\n", "::\n", "::1\n", "999.1.1.1\n", "1.2.3\n", "123.456\n", "01.2.3.4\n", "dead:beef::\n",
	"a:b\n", "%x\n", "1.2.3.4.example\n", "dead.beef\n", "1.1.1.1 1.1.1.1\n",
	"com\n", "_dmarc.example.com\n", "-a.example\n", "a-.example\n",
	strings.Repeat("a", 63) + ".example\n", strings.Repeat("a", 64) + ".example\n",
	strings.Repeat("abcdefgh.", 28) + "a\n", strings.Repeat("abcdefgh.", 28) + "ab\n", strings.Repeat("abcdefgh.", 28) + "a.\n",
	"a.example\n" + strings.Repeat("x", 5000) + "\n",
}

func TestParseListMatchesReference(t *testing.T) {
	for _, c := range equivCases {
		sameAsRef(t, c)
	}
	sameAsRef(t, strings.Join(equivCases, "\n"))
	sameAsRefMerged(t, equivCases[:40]...)
}

func TestNormalizeMatchesReference(t *testing.T) {
	for _, c := range append(equivCases, "WWW.Example.COM.", ".", "a.", "A", "a.b.", "a.b..", strings.Repeat("a.", 127)+"a") {
		c = strings.TrimSuffix(c, "\n")
		n, ok := Normalize(c)
		rn, rok := refNormalize(c)
		if n != rn || ok != rok {
			t.Errorf("%q: %q %v, reference %q %v", c, n, ok, rn, rok)
		}
	}
}

// The files the APK ships, one by one and combined as Blocking.kt combines
// them.
func TestBundledListsMatchReference(t *testing.T) {
	d := "../../android/app/src/main/assets/blocklists/"
	names, _ := filepath.Glob(d + "*.txt")
	if len(names) == 0 {
		t.Skip("assets not found")
	}
	read := func(name string) string {
		b, err := os.ReadFile(d + name)
		if err != nil {
			t.Fatal(err)
		}
		return string(b)
	}
	for _, n := range names {
		sameAsRef(t, read(filepath.Base(n)))
	}
	sameAsRefMerged(t, read("hagezi-pro.txt"), read("tv-extras.txt"))
	sameAsRefMerged(t, read("hagezi-doh.txt"), read("hagezi-doh-ips.txt"), read("tv-doh-ips.txt"))
}

func FuzzParseListEquivalence(f *testing.F) {
	for _, c := range equivCases {
		f.Add(c, uint16(len(c)/2))
	}
	f.Fuzz(func(t *testing.T, s string, cut uint16) {
		sameAsRef(t, s)
		i := min(int(cut), len(s))
		sameAsRefMerged(t, s[:i], s[i:])
		n, ok := Normalize(s)
		if rn, rok := refNormalize(s); n != rn || ok != rok {
			t.Fatalf("Normalize(%q) = %q %v, reference %q %v", s, n, ok, rn, rok)
		}
	})
}
