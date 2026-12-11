// Package geocheck asks public IP-location services where they place a
// tunnel's exit IP, through that tunnel (docs/location-check.md).
//
// Every request goes out through the dialer it is given, so each service
// sees only the tunnel's exit IP: a self-lookup, never the TV's own address.
// The services were picked for keyless HTTPS use under their published terms
// (read 2026-12-11):
//
//   - Cloudflare's trace page (https://1.1.1.1/cdn-cgi/trace): loc= is the
//     country Cloudflare places the IP in. Many streaming services sit
//     behind Cloudflare or use similar data.
//   - country.is (https://api.country.is/): MaxMind GeoLite2's country, the
//     database many services license. Keyless, no request logs.
//   - ipapi.is (https://api.ipapi.is/): its own database's country and
//     network. Keyless use: 30 lookups per IP per day.
//   - proxycheck.io (https://proxycheck.io/v3/<ip>): country plus whether
//     the IP is known as a VPN, proxy or hosting address, and the VPN
//     operator. Keyless: 100 queries per IP per day; a key the user supplies
//     raises that, as its terms ask client software to allow.
//
// A VPN exit IP is shared by many people, so the keyless daily limits can
// already be used up; that shows as an error for that source only.
package geocheck

import (
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"regexp"
	"strings"
	"sync"
	"time"
)

// Source names, in the order results are listed.
const (
	Cloudflare = "Cloudflare"
	CountryIs  = "country.is (MaxMind)"
	IPAPIis    = "ipapi.is"
	Proxycheck = "proxycheck.io"
)

// Endpoints; package variables so tests can use fake servers.
var (
	TraceURL      = "https://1.1.1.1/cdn-cgi/trace"
	CountryIsURL  = "https://api.country.is/"
	IPAPIisURL    = "https://api.ipapi.is/"
	ProxycheckURL = "https://proxycheck.io/v3/"
	// DoHURL resolves names through the tunnel when the dialer can only
	// reach IP addresses (Cloudflare's DNS over HTTPS, JSON API).
	DoHURL = "https://1.1.1.1/dns-query"
	// testTLS lets tests trust their fake servers.
	testTLS *tls.Config
)

const (
	bodyLimit = 64 << 10
	timeout   = 20 * time.Second
)

// Source is one service's answer about the exit IP.
type Source struct {
	Name        string `json:"name"`
	Country     string `json:"country,omitempty"`     // ISO 3166-1 alpha-2
	CountryName string `json:"countryName,omitempty"` // when the service gives a name only
	Network     string `json:"network,omitempty"`     // AS number and organisation
	Type        string `json:"type,omitempty"`        // proxycheck's network type: Residential, Business, Hosting, ...
	VPN         *bool  `json:"vpn,omitempty"`
	Proxy       *bool  `json:"proxy,omitempty"`
	Hosting     *bool  `json:"hosting,omitempty"`
	Operator    string `json:"operator,omitempty"` // the VPN operator proxycheck names
	Err         string `json:"error,omitempty"`
}

// Result is one tunnel's check.
type Result struct {
	IP      string   `json:"ip,omitempty"`
	Sources []Source `json:"sources"`
	Err     string   `json:"error,omitempty"`
}

// Dial opens a TCP connection through the tunnel to addr ("host:port").
type Dial func(ctx context.Context, network, addr string) (net.Conn, error)

var (
	countryCode = regexp.MustCompile(`^[A-Z]{2}$`)
	keyPattern  = regexp.MustCompile(`^[A-Za-z0-9-]{1,64}$`)
)

// ValidKey reports whether key looks like a proxycheck.io API key (letters,
// digits and hyphens); "" means none.
func ValidKey(key string) bool { return key == "" || keyPattern.MatchString(key) }

// Check asks every service about the exit IP of the tunnel dial reaches.
// proxycheckKey is optional.
func Check(ctx context.Context, dial Dial, proxycheckKey string) Result {
	c := client(dial)
	defer c.CloseIdleConnections()
	var res Result
	tr := Source{Name: Cloudflare}
	body, err := get(ctx, c, TraceURL)
	traceFailed := err != nil
	if err != nil {
		tr.Err = err.Error()
	} else {
		for line := range strings.SplitSeq(body, "\n") {
			k, v, _ := strings.Cut(strings.TrimSpace(line), "=")
			switch k {
			case "ip":
				if a, err := netip.ParseAddr(v); err == nil {
					res.IP = a.String()
				}
			case "loc":
				tr.Country = code(v)
			}
		}
		if res.IP == "" {
			tr.Err = "no ip= in the answer"
		}
	}
	res.Sources = []Source{tr, {Name: CountryIs}, {Name: IPAPIis}, {Name: Proxycheck}}
	if traceFailed {
		// The tunnel doesn't answer: don't wait for three more timeouts.
		for i := 1; i < len(res.Sources); i++ {
			res.Sources[i].Err = "not asked: the tunnel didn't answer Cloudflare"
		}
		return res
	}

	var wg sync.WaitGroup
	ask := func(i int, f func() Source) {
		wg.Go(func() {
			// A panic here would end the app (callers recover on their own
			// goroutine only).
			defer func() {
				if p := recover(); p != nil {
					res.Sources[i].Err = fmt.Sprintf("internal error: %v", p)
				}
			}()
			res.Sources[i] = f()
		})
	}
	ask(1, func() Source { return countryIs(ctx, c) })
	ask(2, func() Source { return ipapiIs(ctx, c) })
	ask(3, func() Source { return proxycheck(ctx, c, res.IP, proxycheckKey) })
	wg.Wait()
	return res
}

func client(dial Dial) *http.Client {
	return &http.Client{
		Timeout: timeout,
		Transport: &http.Transport{
			DialContext:         dial,
			TLSClientConfig:     tlsConfig(),
			TLSHandshakeTimeout: timeout,
			DisableKeepAlives:   true,
			ForceAttemptHTTP2:   false,
		},
		// No redirects: every request goes to the address named here.
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}
}

func tlsConfig() *tls.Config {
	if testTLS != nil {
		return testTLS.Clone()
	}
	return &tls.Config{MinVersion: tls.VersionTLS12}
}

// errLimit: the service's daily limit for this exit IP is used up.
var errLimit = errors.New("daily limit for this exit IP reached; try tomorrow")

func get(ctx context.Context, c *http.Client, u string) (string, error) {
	return getAs(ctx, c, u, "application/json")
}

func getAs(ctx context.Context, c *http.Client, u, accept string) (string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("Accept", accept)
	resp, err := c.Do(req)
	if err != nil {
		return "", short(err)
	}
	defer func() { _ = resp.Body.Close() }() // read-only body
	b, err := io.ReadAll(io.LimitReader(resp.Body, bodyLimit))
	if err != nil {
		return "", short(err)
	}
	switch {
	case resp.StatusCode == http.StatusTooManyRequests:
		return "", errLimit
	case resp.StatusCode != http.StatusOK:
		return "", fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return string(b), nil
}

func short(err error) error {
	if errors.Is(err, context.DeadlineExceeded) {
		return errors.New("timed out")
	}
	// Without the URL: it can hold the user's proxycheck.io key.
	if ue, ok := errors.AsType[*url.Error](err); ok {
		err = ue.Err
	}
	s := err.Error()
	if len(s) > 160 {
		s = s[:160]
	}
	return errors.New(s)
}

// code returns s if it's an ISO country code, else "".
func code(s string) string {
	s = strings.ToUpper(strings.TrimSpace(s))
	if countryCode.MatchString(s) {
		return s
	}
	return ""
}

func clip(s string) string {
	s = strings.Map(func(r rune) rune {
		if r < 0x20 || r == 0x7f {
			return -1
		}
		return r
	}, s)
	if len(s) > 80 {
		s = s[:80]
	}
	return s
}

func countryIs(ctx context.Context, c *http.Client) Source {
	s := Source{Name: CountryIs}
	body, err := get(ctx, c, CountryIsURL)
	if err != nil {
		s.Err = err.Error()
		return s
	}
	var v struct {
		Country string `json:"country"`
	}
	if json.Unmarshal([]byte(body), &v) != nil || code(v.Country) == "" {
		s.Err = "unexpected answer"
		return s
	}
	s.Country = code(v.Country)
	return s
}

func ipapiIs(ctx context.Context, c *http.Client) Source {
	s := Source{Name: IPAPIis}
	body, err := get(ctx, c, IPAPIisURL)
	if err != nil {
		s.Err = err.Error()
		return s
	}
	var v struct {
		Country string `json:"country"`
		ASN     string `json:"asn"`
		Error   string `json:"error"`
	}
	if json.Unmarshal([]byte(body), &v) != nil {
		s.Err = "unexpected answer"
		return s
	}
	if v.Country == "" {
		s.Err = "no country in the answer"
		if v.Error != "" {
			s.Err = clip(v.Error)
		}
		return s
	}
	// Keyless answers give the country's English name.
	if cc := code(v.Country); cc != "" {
		s.Country = cc
	} else {
		s.CountryName = clip(v.Country)
	}
	s.Network = clip(v.ASN)
	return s
}

func proxycheck(ctx context.Context, c *http.Client, ip, key string) Source {
	s := Source{Name: Proxycheck}
	a, err := netip.ParseAddr(ip)
	if err != nil {
		s.Err = "needs the exit IP from Cloudflare"
		return s
	}
	u := ProxycheckURL + a.String()
	if key != "" {
		if !ValidKey(key) {
			s.Err = "the key has characters a proxycheck.io key doesn't"
			return s
		}
		u += "?key=" + url.QueryEscape(key)
	}
	body, err := get(ctx, c, u)
	if err != nil {
		s.Err = err.Error()
		return s
	}
	var top map[string]json.RawMessage
	if json.Unmarshal([]byte(body), &top) != nil {
		s.Err = "unexpected answer"
		return s
	}
	var status, message string
	_ = json.Unmarshal(top["status"], &status)
	_ = json.Unmarshal(top["message"], &message)
	raw, ok := top[a.String()]
	if !ok {
		s.Err = "no answer for the exit IP"
		if message != "" {
			s.Err = clip(message)
		} else if status != "" {
			s.Err = clip(status)
		}
		return s
	}
	var v struct {
		Network struct {
			ASN          string `json:"asn"`
			Provider     string `json:"provider"`
			Organisation string `json:"organisation"`
			Type         string `json:"type"`
		} `json:"network"`
		Location struct {
			CountryCode string `json:"country_code"` // what v3 answered on 2026-12-11
			ISOCode     string `json:"isocode"`      // v2's name, in case
		} `json:"location"`
		Detections struct {
			Proxy   *bool `json:"proxy"`
			VPN     *bool `json:"vpn"`
			Hosting *bool `json:"hosting"`
		} `json:"detections"`
		Operator *struct {
			Name string `json:"name"`
		} `json:"operator"`
	}
	if json.Unmarshal(raw, &v) != nil {
		s.Err = "unexpected answer"
		return s
	}
	s.Country = code(v.Location.CountryCode)
	if s.Country == "" {
		s.Country = code(v.Location.ISOCode)
	}
	org := v.Network.Provider
	if org == "" {
		org = v.Network.Organisation
	}
	s.Network = clip(strings.TrimSpace(v.Network.ASN + " " + org))
	s.Type = clip(v.Network.Type)
	s.VPN, s.Proxy, s.Hosting = v.Detections.VPN, v.Detections.Proxy, v.Detections.Hosting
	if v.Operator != nil {
		s.Operator = clip(v.Operator.Name)
	}
	return s
}

// DialIP opens a TCP connection to an IP address through the tunnel.
type DialIP func(ctx context.Context, addr netip.AddrPort) (net.Conn, error)

// DoHDial turns dialIP into a Dial that resolves host names with DNS over
// HTTPS to 1.1.1.1, itself reached through dialIP: no DNS leaves the
// tunnel, and the tunnel needs no UDP.
func DoHDial(dialIP DialIP) Dial {
	var (
		mu    sync.Mutex
		cache = map[string]netip.Addr{}
	)
	ipOnly := func(ctx context.Context, _, addr string) (net.Conn, error) {
		ap, err := netip.ParseAddrPort(addr)
		if err != nil {
			return nil, fmt.Errorf("%s: not an IP address", addr)
		}
		return dialIP(ctx, ap)
	}
	doh := client(ipOnly)
	return func(ctx context.Context, _, addr string) (net.Conn, error) {
		host, port, err := net.SplitHostPort(addr)
		if err != nil {
			return nil, err
		}
		p, err := netip.ParseAddrPort(net.JoinHostPort(host, port))
		if err == nil {
			return dialIP(ctx, p)
		}
		mu.Lock()
		ip, ok := cache[host]
		mu.Unlock()
		if !ok {
			ip, err = resolve(ctx, doh, host)
			if err != nil {
				return nil, err
			}
			mu.Lock()
			cache[host] = ip
			mu.Unlock()
		}
		pn, err := netip.ParseAddrPort(net.JoinHostPort(ip.String(), port))
		if err != nil {
			return nil, err
		}
		return dialIP(ctx, pn)
	}
}

// resolve looks up host's first IPv4 address (Cloudflare's DNS JSON API).
func resolve(ctx context.Context, c *http.Client, host string) (netip.Addr, error) {
	// Cloudflare's JSON API answers only this media type.
	body, err := getAs(ctx, c, DoHURL+"?type=A&name="+url.QueryEscape(host), "application/dns-json")
	if err != nil {
		return netip.Addr{}, fmt.Errorf("looking up %s: %w", host, err)
	}
	var v struct {
		Status int `json:"Status"`
		Answer []struct {
			Type int    `json:"type"`
			Data string `json:"data"`
		} `json:"Answer"`
	}
	if json.Unmarshal([]byte(body), &v) != nil || v.Status != 0 {
		return netip.Addr{}, fmt.Errorf("looking up %s: no answer", host)
	}
	for _, a := range v.Answer {
		if a.Type != 1 { // A
			continue
		}
		if ip, err := netip.ParseAddr(a.Data); err == nil && ip.Is4() && ip.IsGlobalUnicast() && !ip.IsPrivate() {
			return ip, nil
		}
	}
	return netip.Addr{}, fmt.Errorf("looking up %s: no IPv4 address", host)
}
