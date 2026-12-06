package wgconf

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"net/netip"
	"strings"
	"testing"

	"golang.org/x/crypto/curve25519"
)

func genKey(t *testing.T) (privB64, pubB64 string, privHex, pubHex string) {
	t.Helper()
	priv := make([]byte, 32)
	if _, err := rand.Read(priv); err != nil {
		t.Fatal(err)
	}
	pub, err := curve25519.X25519(priv, curve25519.Basepoint)
	if err != nil {
		t.Fatal(err)
	}
	return base64.StdEncoding.EncodeToString(priv), base64.StdEncoding.EncodeToString(pub),
		hex.EncodeToString(priv), hex.EncodeToString(pub)
}

func TestParseConfig(t *testing.T) {
	priv, pub, privHex, pubHex := genKey(t)
	conf := fmt.Sprintf(`# comment
[Interface]
PrivateKey = %s
Address = 10.2.0.2/32, fd00::2/128
DNS = 10.2.0.1, example.internal

[Peer]
PublicKey = %s
AllowedIPs = 0.0.0.0/0, ::/0
Endpoint = 198.51.100.7:51820
PersistentKeepalive = 25
`, priv, pub)
	cfg, err := Parse(conf)
	if err != nil {
		t.Fatal(err)
	}
	if cfg.PrivateKeyHex != privHex || cfg.Peers[0].PublicKeyHex != pubHex {
		t.Fatal("keys not converted to hex correctly")
	}
	if got := fmt.Sprint(cfg.Addresses); got != "[10.2.0.2 fd00::2]" {
		t.Fatalf("addresses = %q", got)
	}
	if len(cfg.DNS) != 1 || cfg.DNS[0].String() != "10.2.0.1" {
		t.Fatalf("dns = %v", cfg.DNS)
	}
	uapi, err := cfg.UAPI(nil)
	if err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{
		"private_key=" + privHex, "public_key=" + pubHex,
		"endpoint=198.51.100.7:51820", "persistent_keepalive_interval=25",
		"allowed_ip=0.0.0.0/0", "allowed_ip=::/0",
	} {
		if !strings.Contains(uapi, want+"\n") {
			t.Errorf("UAPI missing %q", want)
		}
	}
}

func TestParseConfigErrorsDoNotLeakKeys(t *testing.T) {
	priv, _, _, _ := genKey(t)
	_, err := Parse("[Interface]\nPrivateKey = " + priv + "\n")
	if err == nil {
		t.Fatal("expected error for config without Address/Peer")
	}
	if strings.Contains(err.Error(), priv) {
		t.Fatal("error message contains the private key")
	}
	_, err = Parse("[Interface]\nPrivateKey = notbase64!!\n")
	if err == nil || strings.Contains(err.Error(), "notbase64") {
		t.Fatalf("bad key error should be generic, got %v", err)
	}
}

func TestResolveAllOnHostNetwork(t *testing.T) {
	addrs, err := ResolveAllOnHostNetwork("localhost")
	if err != nil {
		t.Skipf("no resolver here: %v", err)
	}
	seen := map[netip.Addr]bool{}
	for _, a := range addrs {
		if seen[a] || a.Is4In6() || !a.IsLoopback() {
			t.Fatalf("addrs %v: repeated, mapped or not loopback", addrs)
		}
		seen[a] = true
	}
	first, err := ResolveOnHostNetwork("localhost")
	if err != nil || first != addrs[0] {
		t.Fatalf("ResolveOnHostNetwork = %v, %v; want %v", first, err, addrs[0])
	}
	if _, err := ResolveAllOnHostNetwork("name.invalid"); err == nil {
		t.Fatal(".invalid resolved")
	}
}
