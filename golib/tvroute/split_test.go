package tvroute

import (
	"bytes"
	"crypto/tls"
	"encoding/binary"
	"encoding/json"
	"net"
	"strings"
	"testing"
	"testing/synctest"
	"time"
)

// helloALPN is clientHello offering protos (nil: no ALPN extension).
func helloALPN(t *testing.T, sni string, protos []string) []byte {
	t.Helper()
	c, s := net.Pipe()
	go func() {
		cl := tls.Client(c, &tls.Config{ServerName: sni, NextProtos: protos})
		_ = cl.SetDeadline(time.Now().Add(2 * time.Second))
		_ = cl.Handshake()
		_ = c.Close()
	}()
	var buf bytes.Buffer
	_ = s.SetReadDeadline(time.Now().Add(2 * time.Second))
	b := make([]byte, 4096)
	for buf.Len() < 5 || buf.Len() < 5+int(binary.BigEndian.Uint16(buf.Bytes()[3:])) {
		n, err := s.Read(b)
		buf.Write(b[:n])
		if err != nil {
			break
		}
	}
	_ = s.Close()
	return buf.Bytes()
}

type splitOut struct {
	On     bool   `json:"on"`
	Mode   string `json:"mode"`
	Resets int64  `json:"resets"`
	Passes int64  `json:"passes"`
	Events []struct {
		Host  string   `json:"host"`
		ALPN  []string `json:"alpn"`
		Reset bool     `json:"reset"`
		Tx    int64    `json:"tx"`
		Rx    int64    `json:"rx"`
	} `json:"events"`
}

func readSplit(t *testing.T, r *Router) splitOut {
	t.Helper()
	var o splitOut
	if err := json.Unmarshal([]byte(r.SplitJSON()), &o); err != nil {
		t.Fatal(err)
	}
	return o
}

// sendHello opens a flow with a SYN and one ClientHello segment and says
// whether the router refused it with a RST.
func sendHello(t *testing.T, r *Router, tn *tunnel, h *hostCapture, sport uint16, sni string, protos []string) (refused bool) {
	t.Helper()
	r.fromApps(tcpTo(t, "203.0.113.7", sport, 443, 0x02, nil))
	before := pushed(tn)
	r.fromApps(tcpTo(t, "203.0.113.7", sport, 443, 0x18, helloALPN(t, sni, protos)))
	got := h.take()
	refused = len(got) == 1 && got[0][20+13]&0x04 != 0
	if refused == (pushed(tn) > before) {
		t.Fatalf("%s %v: refused=%v but forwarded=%v", sni, protos, refused, pushed(tn) > before)
	}
	drain(tn)
	return refused
}

func TestSplitResetsOnlyH2ToListedHost(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	if err := r.SetSplit("uid=10001;mode=h2;minutes=5;hosts=vod-origin-cdn.example"); err != nil {
		t.Fatal(err)
	}
	okhttp := []string{"h2", "http/1.1"}
	builtin := []string{"http/1.1"}
	if !sendHello(t, r, tn, h, 43000, "vod-origin-cdn.example", okhttp) {
		t.Fatal("h2 client to the listed host must be refused")
	}
	if sendHello(t, r, tn, h, 43001, "vod-origin-cdn.example", builtin) {
		t.Fatal("http/1.1-only client must pass")
	}
	if sendHello(t, r, tn, h, 43002, "vod-origin-cdn.example", nil) {
		t.Fatal("client without ALPN must pass")
	}
	if sendHello(t, r, tn, h, 43003, "other.example", okhttp) {
		t.Fatal("other hosts must pass")
	}
	if !sendHello(t, r, tn, h, 43004, "a.vod-origin-cdn.example", okhttp) {
		t.Fatal("subdomains of a listed host match")
	}
	// Later packets of a refused flow stay refused; a passed flow counts bytes.
	r.fromApps(tcpTo(t, "203.0.113.7", 43000, 443, 0x10, []byte("more")))
	if pushed(tn) != 0 {
		t.Fatal("refused flow kept sending")
	}
	h.take()
	r.fromApps(tcpTo(t, "203.0.113.7", 43001, 443, 0x18, []byte("GET / HTTP/1.1\r\n\r\n")))
	o := readSplit(t, r)
	if !o.On || o.Mode != "h2" || o.Resets != 2 || o.Passes != 2 || len(o.Events) != 4 {
		t.Fatalf("%+v", o)
	}
	if e := o.Events[1]; e.Reset || strings.Join(e.ALPN, ",") != "http/1.1" || e.Tx == 0 {
		t.Fatalf("event %+v", e)
	}
}

func TestSplitTraceChangesNothingAndOtherUIDs(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	if err := r.SetSplit("uid=10001;mode=trace;hosts=vod.example"); err != nil {
		t.Fatal(err)
	}
	if sendHello(t, r, tn, h, 43100, "vod.example", []string{"h2"}) {
		t.Fatal("trace mode refused a flow")
	}
	if o := readSplit(t, r); o.Passes != 1 || len(o.Events) != 1 || o.Events[0].ALPN[0] != "h2" {
		t.Fatalf("%+v", o)
	}
	// A rule for another app doesn't touch this one (labRouter's app is 10001).
	if err := r.SetSplit("uid=10002;mode=h2;hosts=vod.example"); err != nil {
		t.Fatal(err)
	}
	if sendHello(t, r, tn, h, 43101, "vod.example", []string{"h2"}) {
		t.Fatal("rule for uid 10002 applied to 10001")
	}
	if o := readSplit(t, r); len(o.Events) != 0 {
		t.Fatalf("new rule must start a new trace: %+v", o)
	}
}

func TestSplitExpiresAndTurnsOff(t *testing.T) {
	synctest.Test(t, testSplitExpiresAndTurnsOff)
}

func testSplitExpiresAndTurnsOff(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	if err := r.SetSplit("uid=10001;mode=h2;minutes=1;hosts=vod.example"); err != nil {
		t.Fatal(err)
	}
	time.Sleep(time.Minute - time.Millisecond)
	if !sendHello(t, r, tn, h, 43199, "vod.example", []string{"h2"}) {
		t.Fatal("rule off before its minute was up")
	}
	time.Sleep(time.Millisecond)
	if sendHello(t, r, tn, h, 43200, "vod.example", []string{"h2"}) {
		t.Fatal("expired rule still refuses")
	}
	if readSplit(t, r).On {
		t.Fatal("expired rule reported on")
	}
	if err := r.SetSplit("uid=10001;mode=h2;hosts=vod.example"); err != nil {
		t.Fatal(err)
	}
	if err := r.SetSplit("off"); err != nil {
		t.Fatal(err)
	}
	if sendHello(t, r, tn, h, 43201, "vod.example", []string{"h2"}) {
		t.Fatal("rule still on after off")
	}
}

func TestSplitNeedsBlockingOnForTheApp(t *testing.T) {
	r, tn, h := labRouter(t, fullConf)
	if err := r.SetSplit("uid=10001;mode=h2;hosts=vod.example"); err != nil {
		t.Fatal(err)
	}
	if err := r.SetAppLevels("10001=0"); err != nil { // blocking Off for the app
		t.Fatal(err)
	}
	if sendHello(t, r, tn, h, 43300, "vod.example", []string{"h2"}) {
		t.Fatal("Off level must not be inspected")
	}
}

func TestSetSplitRejectsBadSpecs(t *testing.T) {
	r, _, _ := labRouter(t, fullConf)
	for _, s := range []string{
		"uid=10001",                              // no hosts
		"hosts=a.example",                        // no uid
		"uid=1000;hosts=a.example",               // system uid
		"uid=10001;hosts=a.example;mode=all",     // unknown mode
		"uid=10001;hosts=a.example;minutes=0",    // too short
		"uid=10001;hosts=a.example;minutes=9999", // too long
		"uid=10001;hosts=localhost",              // not a domain
		"uid=10001;hosts=a.example;x=1",          // unknown key
		"uid=10001;hosts=a,b,c,d,e,f,g,h,i",      // bad hosts
		"nonsense",
	} {
		if err := r.SetSplit(s); err == nil {
			t.Errorf("%q accepted", s)
		}
	}
	if readSplit(t, r).On {
		t.Fatal("a rejected spec turned the rule on")
	}
}
