// Package filter is TV Router's blocking engine: a compact domain
// blocklist and safe parsers for DNS messages, TLS ClientHello and QUIC
// Initial packets. Every parser takes untrusted bytes and must never panic
// (each has a native Go fuzz test).
package filter

import (
	"bufio"
	"errors"
	"io"
	"net/netip"
	"slices"
	"strings"
)

// List is a set of blocked domains. A domain blocks itself and all its
// subdomains (the "wildcard domains" semantics of HaGeZi and OISD lists).
//
// Only 64-bit FNV-1a hashes are kept, sorted, so 250k domains cost 2 MB
// instead of ~25 MB for a map of strings on 32-bit ARM. A false match needs
// a 64-bit collision: with n = 300k entries and ~5 suffix lookups per query
// the chance per query is about 5n/2^64 ≈ 8e-14.
type List struct {
	h []uint64
}

// MaxEntries caps a parsed list so a hostile or broken file can't exhaust
// memory (8 bytes each: 2M entries = 16 MB).
const MaxEntries = 2_000_000

// ParseList reads a domains file. Accepted line forms:
//
//	example.com              (plain / wildcard-domains lists)
//	*.example.com            (wildcard)
//	0.0.0.0 example.com      (hosts files; 127.0.0.1 too)
//	||example.com^           (adblock-style domain rules, no modifiers)
//
// Comments (#, !) and anything else are skipped and counted as skipped.
func ParseList(text string) (l *List, kept, skipped int, err error) {
	return ParseListReader(strings.NewReader(text))
}

// ParseListReader is ParseList reading a stream, so a multi-megabyte file
// is never held in memory whole (measured on the TV: three lists read at
// once briefly cost +22 MB).
func ParseListReader(rd io.Reader) (l *List, kept, skipped int, err error) {
	l, _, kept, skipped, err = ParseListAddrsReader(rd)
	return
}

// MaxAddrs caps the IP addresses kept from one list file.
const MaxAddrs = 65_536

// ParseListAddrsReader is ParseListReader that also returns the lines that
// are a bare IP address (e.g. HaGeZi's ips/doh.txt). Address lines are never
// hashed as domains.
func ParseListAddrsReader(rd io.Reader) (l *List, addrs []netip.Addr, kept, skipped int, err error) {
	defer func() {
		if r := recover(); r != nil {
			l, addrs, err = nil, nil, errors.New("internal error parsing list")
		}
	}()
	hs := make([]uint64, 0, 1024)
	sc := bufio.NewScanner(rd)
	sc.Buffer(make([]byte, 4096), 4096)
	for sc.Scan() {
		if a, isIP, ok := lineAddr(sc.Text()); isIP {
			if !ok {
				skipped++
				continue
			}
			if len(addrs) >= MaxAddrs {
				return nil, nil, 0, 0, errors.New("list has too many addresses")
			}
			addrs = append(addrs, a)
			continue
		}
		d, ok := lineDomain(sc.Text())
		if !ok {
			if t := strings.TrimSpace(sc.Text()); t != "" && t[0] != '#' && t[0] != '!' {
				skipped++
			}
			continue
		}
		if len(hs) >= MaxEntries {
			return nil, nil, 0, 0, errors.New("list too large")
		}
		hs = append(hs, Hash(d))
	}
	if err := sc.Err(); err != nil {
		return nil, nil, 0, 0, err
	}
	slices.Sort(hs)
	hs = slices.Compact(hs)
	return &List{h: slices.Clip(hs)}, addrs, len(hs), skipped, nil
}

// lineAddr reports whether a line is only an IPv4 or IPv6 address (with an
// optional trailing # comment); such a line is never a domain. ok=false
// for zoned, unspecified and loopback addresses, which are skipped.
func lineAddr(line string) (a netip.Addr, isIP, ok bool) {
	if i := strings.IndexByte(line, '#'); i >= 0 {
		line = line[:i]
	}
	line = strings.TrimSpace(line)
	if line == "" || strings.ContainsAny(line, " \t") {
		return netip.Addr{}, false, false
	}
	a, err := netip.ParseAddr(line)
	if err != nil {
		return netip.Addr{}, false, false
	}
	if a.Zone() != "" || a.IsUnspecified() || a.IsLoopback() {
		return netip.Addr{}, true, false
	}
	return a.Unmap(), true, true
}

func lineDomain(line string) (string, bool) {
	line = strings.TrimSpace(line)
	if line == "" || line[0] == '#' || line[0] == '!' {
		return "", false
	}
	if i := strings.IndexByte(line, '#'); i >= 0 {
		line = strings.TrimSpace(line[:i])
	}
	if strings.HasPrefix(line, "||") {
		if !strings.HasSuffix(line, "^") {
			return "", false // has modifiers or a path: not a plain domain rule
		}
		line = line[2 : len(line)-1]
	} else if f := strings.Fields(line); len(f) == 2 && (f[0] == "0.0.0.0" || f[0] == "127.0.0.1" || f[0] == "::" || f[0] == "::1") {
		line = f[1]
	} else if len(f) != 1 {
		return "", false
	}
	line = strings.TrimPrefix(line, "*.")
	d, ok := Normalize(line)
	if !ok || d == "localhost" || d == "localhost.localdomain" || d == "local" || d == "0.0.0.0" || !strings.Contains(d, ".") {
		return "", false
	}
	return d, true
}

// Normalize lowercases a host name, drops one trailing dot, and checks it
// is a plausible DNS name (letters, digits, '-', '_', '.'; labels 1–63;
// total ≤ 253).
func Normalize(s string) (string, bool) {
	s = strings.TrimSuffix(s, ".")
	if len(s) == 0 || len(s) > 253 {
		return "", false
	}
	b := []byte(s)
	label := 0
	for i, c := range b {
		switch {
		case c >= 'A' && c <= 'Z':
			b[i] = c + 32
		case c >= 'a' && c <= 'z', c >= '0' && c <= '9', c == '-', c == '_':
		case c == '.':
			if label == 0 {
				return "", false
			}
			label = -1
		default:
			return "", false
		}
		label++
		if label > 63 {
			return "", false
		}
	}
	if label == 0 {
		return "", false
	}
	return string(b), true
}

// Hash is 64-bit FNV-1a of a normalized name.
func Hash(s string) uint64 {
	h := uint64(14695981039346656037)
	for i := range len(s) {
		h ^= uint64(s[i])
		h *= 1099511628211
	}
	return h
}

// Len is the number of distinct entries.
func (l *List) Len() int {
	if l == nil {
		return 0
	}
	return len(l.h)
}

// Bytes is the memory the entries use.
func (l *List) Bytes() int { return l.Len() * 8 }

// Match reports whether name or any parent domain is listed, and which
// suffix matched. name must already be normalized.
func (l *List) Match(name string) (string, bool) {
	if l == nil || len(l.h) == 0 {
		return "", false
	}
	for s := name; ; {
		if _, ok := slices.BinarySearch(l.h, Hash(s)); ok {
			return s, true
		}
		i := strings.IndexByte(s, '.')
		if i < 0 || i == len(s)-1 {
			return "", false
		}
		s = s[i+1:]
	}
}

// Merge returns a list holding every entry of ls.
func Merge(ls ...*List) *List {
	var n int
	for _, l := range ls {
		n += l.Len()
	}
	hs := make([]uint64, 0, n)
	for _, l := range ls {
		if l != nil {
			hs = append(hs, l.h...)
		}
	}
	slices.Sort(hs)
	return &List{h: slices.Clip(slices.Compact(hs))}
}
