// Package leakcheck fails a test binary that leaves leaked goroutines behind.
//
// It uses Go 1.27's goroutine leak profile ("goroutineleak" in runtime/pprof,
// generally available since Go 1.27 per the release notes). Writing that
// profile first runs a GC cycle that finds goroutines blocked forever on a
// channel, mutex or other primitive that nothing else can reach, so it reports
// real leaks and not goroutines that are merely still running.
//
// TV Router runs for weeks and rebuilds tunnels on every route change and
// network change, so one goroutine leaked per reconnect would grow without
// bound. Each package that starts goroutines calls Main from its TestMain.
package leakcheck

import (
	"bytes"
	"errors"
	"fmt"
	"os"
	"runtime/pprof"
	"strconv"
	"strings"
	"testing"
)

// Count runs leak detection and returns the number of leaked goroutines plus
// the profile text (debug=1: stacks grouped by count).
func Count() (int, string, error) {
	p := pprof.Lookup("goroutineleak")
	if p == nil {
		return 0, "", errors.New("goroutineleak profile not available (needs Go 1.27+)")
	}
	var buf bytes.Buffer
	if err := p.WriteTo(&buf, 1); err != nil {
		return 0, "", err
	}
	text := buf.String()
	// First line: "goroutineleak profile: total N".
	first, _, _ := strings.Cut(text, "\n")
	i := strings.LastIndex(first, "total ")
	if i < 0 {
		return 0, text, fmt.Errorf("unexpected profile header %q", first)
	}
	n, err := strconv.Atoi(strings.TrimSpace(first[i+len("total "):]))
	if err != nil {
		return 0, text, fmt.Errorf("unexpected profile header %q", first)
	}
	return n, text, nil
}

// Main runs the package's tests, then fails the run if any goroutine leaked.
func Main(m *testing.M) {
	code := m.Run()
	if code == 0 {
		n, text, err := Count()
		switch {
		case err != nil:
			fmt.Fprintln(os.Stderr, "leakcheck:", err)
			code = 1
		case n > 0:
			fmt.Fprintf(os.Stderr, "leakcheck: %d goroutine(s) leaked:\n%s\n", n, text)
			code = 1
		}
	}
	os.Exit(code)
}
