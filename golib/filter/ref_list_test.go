package filter

import (
	"bufio"
	"errors"
	"io"
	"net/netip"
	"slices"
	"strings"
)

// The list parser as it was before it stopped allocating per line, kept
// only as the reference the equivalence tests and fuzz targets compare the
// current parser against. Hash and List are shared: the reference must
// produce the very same hashes.

func refParseListAddrsReader(rd io.Reader) (l *List, addrs []netip.Addr, kept, skipped int, err error) {
	defer func() {
		if r := recover(); r != nil {
			l, addrs, err = nil, nil, errors.New("internal error parsing list")
		}
	}()
	hs := make([]uint64, 0, 1024)
	sc := bufio.NewScanner(rd)
	sc.Buffer(make([]byte, 4096), 4096)
	for sc.Scan() {
		if a, isIP, ok := refLineAddr(sc.Text()); isIP {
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
		d, ok := refLineDomain(sc.Text())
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

func refLineAddr(line string) (a netip.Addr, isIP, ok bool) {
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

func refLineDomain(line string) (string, bool) {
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
	d, ok := refNormalize(line)
	if !ok || d == "localhost" || d == "localhost.localdomain" || d == "local" || d == "0.0.0.0" || !strings.Contains(d, ".") {
		return "", false
	}
	return d, true
}

// Normalize lowercases a host name, drops one trailing dot, and checks it
// is a plausible DNS name (letters, digits, '-', '_', '.'; labels 1–63;
// total ≤ 253).
func refNormalize(s string) (string, bool) {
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

func refMerge(ls ...*List) *List {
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
