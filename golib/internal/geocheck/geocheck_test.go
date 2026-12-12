package geocheck

import (
	"context"
	"crypto/tls"
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"strings"
	"sync"
	"testing"
	"testing/synctest"
	"time"

	"github.com/legogit007/tv-router/golib/internal/leakcheck"
)

func TestMain(m *testing.M) { leakcheck.Main(m) }

const exitIP = "203.0.113.9"

// fake serves every service on one TLS server; dial sends every address to it
// and records which hosts were asked for.
type fake struct {
	srv   *httptest.Server
	mu    sync.Mutex
	hosts []string
	paths []string
}

func newFake(t *testing.T, h http.HandlerFunc) *fake {
	t.Helper()
	f := &fake{}
	f.srv = httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		f.mu.Lock()
		f.paths = append(f.paths, r.Host+r.URL.RequestURI())
		f.mu.Unlock()
		h(w, r)
	}))
	t.Cleanup(f.srv.Close)
	old := []string{TraceURL, CountryIsURL, IPAPIisURL, ProxycheckURL, DoHURL}
	TraceURL = "https://1.1.1.1/cdn-cgi/trace"
	CountryIsURL = "https://api.country.is/"
	IPAPIisURL = "https://api.ipapi.is/"
	ProxycheckURL = "https://proxycheck.io/v3/"
	DoHURL = "https://1.1.1.1/dns-query"
	testTLS = &tls.Config{InsecureSkipVerify: true} //nolint:gosec // test server's own certificate
	t.Cleanup(func() {
		TraceURL, CountryIsURL, IPAPIisURL, ProxycheckURL, DoHURL = old[0], old[1], old[2], old[3], old[4]
		testTLS = nil
	})
	return f
}

// dialIP pretends to reach ap through a tunnel: it records the address and
// connects to the fake server instead.
func (f *fake) dialIP(ctx context.Context, ap netip.AddrPort) (net.Conn, error) {
	f.mu.Lock()
	f.hosts = append(f.hosts, ap.String())
	f.mu.Unlock()
	var d net.Dialer
	return d.DialContext(ctx, "tcp", f.srv.Listener.Addr().String())
}

func services(w http.ResponseWriter, r *http.Request) {
	switch {
	case r.URL.Path == "/cdn-cgi/trace":
		_, _ = w.Write([]byte("fl=1\nip=" + exitIP + "\nloc=SG\ncolo=SIN\n"))
	case r.URL.Path == "/dns-query":
		if r.Header.Get("Accept") != "application/dns-json" {
			http.Error(w, "bad accept", http.StatusBadRequest)
			return
		}
		ips := map[string]string{"api.country.is": "104.26.0.226", "api.ipapi.is": "198.51.100.20", "proxycheck.io": "198.51.100.30"}
		_, _ = w.Write([]byte(`{"Status":0,"Answer":[{"type":5,"data":"x."},{"type":1,"data":"` + ips[r.URL.Query().Get("name")] + `"}]}`))
	case r.Host == "api.country.is":
		_, _ = w.Write([]byte(`{"ip":"` + exitIP + `","country":"IN"}`))
	case r.Host == "api.ipapi.is":
		_, _ = w.Write([]byte(`{"ip":"` + exitIP + `","asn":"AS9009 M247 Europe SRL","country":"Singapore"}`))
	case r.Host == "proxycheck.io":
		if r.URL.Path != "/v3/"+exitIP {
			http.NotFound(w, r)
			return
		}
		_, _ = w.Write([]byte(`{"status":"ok","` + exitIP + `":{"network":{"asn":"AS9009","provider":"M247 Europe SRL","type":"Hosting"},` +
			`"location":{"country_code":"IN"},"detections":{"proxy":false,"vpn":true,"hosting":true},"operator":{"name":"Example VPN"}}}`))
	default:
		http.NotFound(w, r)
	}
}

func TestCheck(t *testing.T) {
	f := newFake(t, services)
	res := Check(t.Context(), DoHDial(f.dialIP), "")
	if res.IP != exitIP || len(res.Sources) != 4 {
		t.Fatalf("%+v", res)
	}
	by := map[string]Source{}
	for _, s := range res.Sources {
		if s.Err != "" {
			t.Fatalf("%s: %s", s.Name, s.Err)
		}
		by[s.Name] = s
	}
	if by[Cloudflare].Country != "SG" || by[CountryIs].Country != "IN" || by[IPAPIis].CountryName != "Singapore" ||
		by[IPAPIis].Network != "AS9009 M247 Europe SRL" {
		t.Fatalf("%+v", by)
	}
	p := by[Proxycheck]
	if p.Country != "IN" || p.VPN == nil || !*p.VPN || p.Hosting == nil || !*p.Hosting || p.Operator != "Example VPN" ||
		p.Network != "AS9009 M247 Europe SRL" || p.Type != "Hosting" {
		t.Fatalf("proxycheck %+v", p)
	}
	// Every connection went to an IP address (names resolved by DoH), and
	// the services saw no key.
	for _, h := range f.hosts {
		if _, err := netip.ParseAddrPort(h); err != nil {
			t.Fatalf("dialled %q", h)
		}
	}
	for _, p := range f.paths {
		if strings.Contains(p, "key=") {
			t.Fatalf("key sent: %s", p)
		}
	}
}

func TestCheckKeyAndLimits(t *testing.T) {
	f := newFake(t, func(w http.ResponseWriter, r *http.Request) {
		switch r.Host {
		case "api.country.is", "api.ipapi.is":
			http.Error(w, "slow down", http.StatusTooManyRequests)
		case "proxycheck.io":
			_, _ = w.Write([]byte(`{"status":"denied","message":"Your access has been blocked."}`))
		default:
			services(w, r)
		}
	})
	res := Check(t.Context(), DoHDial(f.dialIP), "abc-123")
	if res.Sources[0].Country != "SG" || res.Sources[1].Err != errLimit.Error() || res.Sources[2].Err != errLimit.Error() ||
		res.Sources[3].Err != "Your access has been blocked." {
		t.Fatalf("%+v", res.Sources)
	}
	found := false
	for _, p := range f.paths {
		found = found || strings.HasSuffix(p, "/v3/"+exitIP+"?key=abc-123")
	}
	if !found {
		t.Fatalf("key not sent: %v", f.paths)
	}
	if ValidKey("abc&x=1") || ValidKey(strings.Repeat("a", 65)) || !ValidKey("") {
		t.Fatal("ValidKey")
	}
}

func TestCheckRejectsOddAnswers(t *testing.T) {
	f := newFake(t, func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/cdn-cgi/trace":
			_, _ = w.Write([]byte("ip=not-an-ip\nloc=<b>\n"))
		case "/dns-query":
			// A private address is never dialled.
			_, _ = w.Write([]byte(`{"Status":0,"Answer":[{"type":1,"data":"192.168.1.1"}]}`))
		default:
			services(w, r)
		}
	})
	res := Check(t.Context(), DoHDial(f.dialIP), "")
	if res.IP != "" || res.Sources[0].Err == "" || res.Sources[0].Country != "" {
		t.Fatalf("trace %+v", res)
	}
	if !strings.Contains(res.Sources[1].Err, "no IPv4 address") || res.Sources[3].Err == "" {
		t.Fatalf("%+v", res.Sources)
	}
	for _, h := range f.hosts {
		if strings.HasPrefix(h, "192.168.") {
			t.Fatal("dialled a private address")
		}
	}
}

func TestErrorsHideTheKey(t *testing.T) {
	newFake(t, services)
	// Nothing answers: every request fails at the dial.
	dead := func(context.Context, netip.AddrPort) (net.Conn, error) { return nil, errors.New("tunnel down") }
	res := Check(t.Context(), DoHDial(dead), "secret-key-1")
	for _, s := range res.Sources {
		if strings.Contains(s.Err, "secret-key-1") || strings.Contains(s.Err, "https://") {
			t.Fatalf("%s: %q", s.Name, s.Err)
		}
	}
	// proxycheck needs the exit IP, which the trace didn't give.
	pc := proxycheck(t.Context(), client(func(ctx context.Context, _, _ string) (net.Conn, error) {
		return nil, errors.New("tunnel down")
	}), exitIP, "secret-key-1")
	if pc.Err == "" || strings.Contains(pc.Err, "secret-key-1") {
		t.Fatalf("%q", pc.Err)
	}
}

// A tunnel that takes the connection but never answers costs one timeout,
// not four: the other services aren't asked once Cloudflare's trace fails.
func TestSilentTunnelTimesOutOnce(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		var mu sync.Mutex
		var held []net.Conn
		dialIP := func(ctx context.Context, ap netip.AddrPort) (net.Conn, error) {
			c, s := net.Pipe() // s is never read: the request never gets anywhere
			mu.Lock()
			held = append(held, s)
			mu.Unlock()
			return c, nil
		}
		start := time.Now()
		res := Check(t.Context(), DoHDial(dialIP), "")
		if took := time.Since(start); took != timeout {
			t.Errorf("check took %v, want one timeout (%v)", took, timeout)
		}
		if res.IP != "" || res.Sources[0].Err == "" {
			t.Errorf("trace: %+v", res)
		}
		for _, s := range res.Sources[1:] {
			if !strings.HasPrefix(s.Err, "not asked") {
				t.Errorf("%s was asked: %q", s.Name, s.Err)
			}
		}
		mu.Lock()
		defer mu.Unlock()
		if len(held) != 1 {
			t.Errorf("%d connections opened, want 1", len(held))
		}
		for _, s := range held {
			_ = s.Close()
		}
	})
}
