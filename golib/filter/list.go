// Package filter is TV Router's blocking engine: a compact domain
// blocklist and safe parsers for DNS messages, TLS ClientHello and QUIC
// Initial packets. Every parser takes untrusted bytes and must never panic
// (each has a native Go fuzz test).
package filter

import (
	"bufio"
	"bytes"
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
	var b ListBuilder
	if addrs, skipped, err = b.Add(rd); err != nil {
		return nil, nil, 0, 0, err
	}
	l = b.List()
	return l, addrs, l.Len(), skipped, nil
}

// ListBuilder reads several list files into one List, so a list made of
// many files is sorted once and never copied whole into a merged list.
// The zero value is ready to use. A ListBuilder is not safe for concurrent
// use.
type ListBuilder struct {
	// Hashes go into fixed chunks rather than one growing slice: growing
	// copies every entry again each time (about 5x the final size in
	// garbage for 250k names) and briefly holds the old and new arrays.
	full [][]uint64
	cur  []uint64
	n    int
}

// Chunk sizes: small lists (an allow list typed by hand) stay small, big
// ones use 64 KB chunks.
const (
	minChunk = 256
	maxChunk = 8192
)

func (b *ListBuilder) add(h uint64) {
	if len(b.cur) == cap(b.cur) {
		if b.cur != nil {
			b.full = append(b.full, b.cur)
		}
		b.cur = make([]uint64, 0, min(max(b.n, minChunk), maxChunk))
	}
	b.cur = append(b.cur, h)
	b.n++
}

// Add reads one list file (the forms ParseList accepts) into the builder
// and returns its bare IP address lines and the number of lines skipped.
// MaxEntries and MaxAddrs apply to each file. After an error the builder
// holds part of the file and should be dropped.
func (b *ListBuilder) Add(rd io.Reader) (addrs []netip.Addr, skipped int, err error) {
	defer func() {
		if r := recover(); r != nil {
			addrs, err = nil, errors.New("internal error parsing list")
		}
	}()
	n := 0
	sc := bufio.NewScanner(rd)
	sc.Buffer(make([]byte, 4096), 4096)
	for sc.Scan() {
		// Bytes, not Text: Text copies every line into a new string.
		line := sc.Bytes()
		if a, isIP, ok := lineAddr(line); isIP {
			if !ok {
				skipped++
				continue
			}
			if len(addrs) >= MaxAddrs {
				return nil, 0, errors.New("list has too many addresses")
			}
			addrs = append(addrs, a)
			continue
		}
		h, ok := lineDomain(line)
		if !ok {
			if t := bytes.TrimSpace(line); len(t) != 0 && t[0] != '#' && t[0] != '!' {
				skipped++
			}
			continue
		}
		if n >= MaxEntries {
			return nil, 0, errors.New("list too large")
		}
		n++
		b.add(h)
	}
	if err := sc.Err(); err != nil {
		return nil, 0, err
	}
	return addrs, skipped, nil
}

// List returns the distinct entries read so far and empties the builder.
func (b *ListBuilder) List() *List {
	hs := make([]uint64, 0, b.n)
	for _, c := range b.full {
		hs = append(hs, c...)
	}
	hs = append(hs, b.cur...)
	*b = ListBuilder{}
	slices.Sort(hs)
	return &List{h: slices.Clip(slices.Compact(hs))}
}

// lineAddr reports whether a line is only an IPv4 or IPv6 address (with an
// optional trailing # comment); such a line is never a domain. ok=false
// for zoned, unspecified and loopback addresses, which are skipped.
func lineAddr(line []byte) (a netip.Addr, isIP, ok bool) {
	if i := bytes.IndexByte(line, '#'); i >= 0 {
		line = line[:i]
	}
	line = bytes.TrimSpace(line)
	if len(line) == 0 || bytes.ContainsAny(line, " \t") || !mayBeAddr(line) {
		return netip.Addr{}, false, false
	}
	a, err := netip.ParseAddr(string(line))
	if err != nil {
		return netip.Addr{}, false, false
	}
	if a.Zone() != "" || a.IsUnspecified() || a.IsLoopback() {
		return netip.Addr{}, true, false
	}
	return a.Unmap(), true, true
}

// mayBeAddr is false for a string netip.ParseAddr is sure to reject: one
// with no ':' (so not IPv6) and a byte other than a digit or '.' (so not
// IPv4). It saves building a string and an error value for each domain
// line, which was a fifth of a list load's allocations.
func mayBeAddr(s []byte) bool {
	if bytes.IndexByte(s, ':') >= 0 {
		return true
	}
	for _, c := range s {
		if (c < '0' || c > '9') && c != '.' {
			return false
		}
	}
	return true
}

// lineDomain returns the hash of the domain a line lists. It works on the
// line's bytes in place: one list load used to make four strings a line.
func lineDomain(line []byte) (uint64, bool) {
	line = bytes.TrimSpace(line)
	if len(line) == 0 || line[0] == '#' || line[0] == '!' {
		return 0, false
	}
	if i := bytes.IndexByte(line, '#'); i >= 0 {
		line = bytes.TrimSpace(line[:i])
	}
	if bytes.HasPrefix(line, []byte("||")) {
		if !bytes.HasSuffix(line, []byte("^")) {
			return 0, false // has modifiers or a path: not a plain domain rule
		}
		line = line[2 : len(line)-1]
	} else {
		var f [2][]byte
		n := 0
		for w := range bytes.FieldsSeq(line) {
			if n == len(f) {
				return 0, false
			}
			f[n] = w
			n++
		}
		switch {
		case n == 2 && isNullAddr(f[0]):
			line = f[1]
		case n != 1:
			return 0, false
		}
	}
	line = bytes.TrimPrefix(line, []byte("*."))
	line = bytes.TrimSuffix(line, []byte("."))
	if _, ok := checkName(line); !ok || bytes.IndexByte(line, '.') < 0 || isReserved(line) {
		return 0, false
	}
	return hashLower(line), true
}

// isNullAddr reports the addresses hosts files point blocked names at.
func isNullAddr(b []byte) bool {
	switch string(b) {
	case "0.0.0.0", "127.0.0.1", "::", "::1":
		return true
	}
	return false
}

// isReserved reports local names a hosts file lists that must never be
// blocked. b has passed checkName, so it is ASCII.
func isReserved(b []byte) bool {
	for _, r := range [...]string{"localhost", "localhost.localdomain", "local", "0.0.0.0"} {
		if bytes.EqualFold(b, []byte(r)) {
			return true
		}
	}
	return false
}

// Normalize lowercases a host name, drops one trailing dot, and checks it
// is a plausible DNS name (letters, digits, '-', '_', '.'; labels 1–63;
// total ≤ 253). An already-normalized s is returned as is, sharing its
// memory, instead of being copied.
func Normalize(s string) (string, bool) {
	s = strings.TrimSuffix(s, ".")
	upper, ok := checkName(s)
	if !ok {
		return "", false
	}
	if !upper {
		return s, true // already normalized: no copy needed
	}
	b := []byte(s)
	for i, c := range b {
		if c >= 'A' && c <= 'Z' {
			b[i] = c + 32
		}
	}
	return string(b), true
}

// checkName reports whether s, with any trailing dot already removed, is a
// plausible DNS name, and whether it has upper-case letters.
func checkName[S string | []byte](s S) (upper, ok bool) {
	if len(s) == 0 || len(s) > 253 {
		return false, false
	}
	label := 0
	for i := range len(s) {
		switch c := s[i]; {
		case c >= 'A' && c <= 'Z':
			upper = true
		case c >= 'a' && c <= 'z', c >= '0' && c <= '9', c == '-', c == '_':
		case c == '.':
			if label == 0 {
				return false, false
			}
			label = -1
		default:
			return false, false
		}
		label++
		if label > 63 {
			return false, false
		}
	}
	return upper, label != 0
}

// hashLower is Hash of the lower-cased b, without making that string.
func hashLower(b []byte) uint64 {
	h := uint64(14695981039346656037)
	for _, c := range b {
		if c >= 'A' && c <= 'Z' {
			c += 32
		}
		h ^= uint64(c)
		h *= 1099511628211
	}
	return h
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
