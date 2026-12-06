// Command listsign makes the signing key for TV Router's blocklist updates
// and builds signed update bundles (internal/listbundle). It runs on a
// computer only; gomobile doesn't bind it.
//
//	go run ./cmd/listsign keygen -key ~/.tvrouter/lists.key -pub ../android/app/src/main/assets/blocklists/update-key.pub
//	go run ./cmd/listsign build  -key ~/.tvrouter/lists.key -fetch -out lists.tvrl
//	go run ./cmd/listsign build  -key ~/.tvrouter/lists.key -own-only -out lists.tvrl
//	go run ./cmd/listsign build  -key ~/.tvrouter/lists.key -from DIR -out lists.tvrl
//
// -fetch downloads HaGeZi's current files from jsDelivr (the mirror the
// HaGeZi README lists) over the computer's own connection and adds TV Router's
// own lists (tv-extras.txt, tv-doh-ips.txt, tv-ad-decision.txt) from -own,
// by default the project's assets/blocklists folder (-own "" leaves them
// out). -own-only bundles just TV Router's own lists. -from uses whichever
// of the six list files are in DIR.
//
// The TV takes a bundle only if at least one list in it is newer than the
// one in use and none is older, so after editing one of your own lists,
// raise the "# Version:" line at its top (e.g. 2026.1121.0900.1).
//
// The private key never leaves the key file; keep it out of this project
// folder.
package main

import (
	"crypto/ed25519"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"flag"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/legogit007/tv-router/golib/internal/listbundle"
)

// own are TV Router's own lists, kept in the project's assets.
var own = []string{"tv-extras.txt", "tv-doh-ips.txt", "tv-ad-decision.txt"}

// sources are HaGeZi's files in the format TV Router bundles; the TV's own
// downloads use the same ones (listbundle.Sources).
var sources = listbundle.Sources

func main() {
	if len(os.Args) < 2 {
		usage()
	}
	var err error
	switch os.Args[1] {
	case "keygen":
		err = keygen(os.Args[2:])
	case "build":
		err = build(os.Args[2:])
	default:
		usage()
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, "listsign:", err)
		os.Exit(1)
	}
}

func usage() {
	fmt.Fprintln(os.Stderr, "usage: listsign keygen -key FILE -pub FILE | build -key FILE (-fetch | -from DIR) -out FILE")
	os.Exit(2)
}

func expand(p string) string {
	if rest, ok := strings.CutPrefix(p, "~/"); ok {
		if h, err := os.UserHomeDir(); err == nil {
			return filepath.Join(h, rest)
		}
	}
	return p
}

func keygen(args []string) error {
	fs := flag.NewFlagSet("keygen", flag.ExitOnError)
	keyPath := fs.String("key", "", "private key file to create (kept on this computer)")
	pubPath := fs.String("pub", "", "public key file to write (goes into the APK)")
	_ = fs.Parse(args)
	if *keyPath == "" || *pubPath == "" {
		usage()
	}
	kp := expand(*keyPath)
	pub, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(kp), 0o700); err != nil {
		return err
	}
	// O_EXCL: never overwrite a key, or every TV built with the old public
	// key would reject new bundles.
	f, err := os.OpenFile(kp, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o600) // #nosec G304 -- desktop tool: path the user gives
	if err != nil {
		return fmt.Errorf("%w (an existing key is never overwritten)", err)
	}
	_, err = fmt.Fprintln(f, base64.StdEncoding.EncodeToString(priv.Seed()))
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		return err
	}
	pubText := base64.StdEncoding.EncodeToString(pub) + "\n"
	if err := os.WriteFile(expand(*pubPath), []byte(pubText), 0o600); err != nil {
		return err
	}
	fmt.Printf("Private key: %s (keep it safe; don't put it in the project)\nPublic key:  %s", kp, pubText)
	return nil
}

func readKey(p string) (ed25519.PrivateKey, error) {
	b, err := os.ReadFile(expand(p))
	if err != nil {
		return nil, err
	}
	seed, err := base64.StdEncoding.DecodeString(strings.TrimSpace(string(b)))
	if err != nil || len(seed) != ed25519.SeedSize {
		return nil, errors.New("not a listsign private key")
	}
	return ed25519.NewKeyFromSeed(seed), nil
}

func build(args []string) error {
	fs := flag.NewFlagSet("build", flag.ExitOnError)
	keyPath := fs.String("key", "", "private key file from keygen")
	fetch := fs.Bool("fetch", false, "download HaGeZi's current files from jsDelivr, plus your own lists from -own")
	ownOnly := fs.Bool("own-only", false, "bundle only TV Router's own lists from -own")
	ownDir := fs.String("own", "../android/app/src/main/assets/blocklists", "folder with TV Router's own lists (\"\" = leave them out of -fetch)")
	from := fs.String("from", "", "folder holding any of the six list files")
	out := fs.String("out", "lists.tvrl", "bundle to write")
	_ = fs.Parse(args)
	modes := 0
	for _, on := range []bool{*fetch, *ownOnly, *from != ""} {
		if on {
			modes++
		}
	}
	if *keyPath == "" || modes != 1 || (*ownOnly && *ownDir == "") {
		usage()
	}
	priv, err := readKey(*keyPath)
	if err != nil {
		return err
	}
	files := map[string]string{}
	addFrom := func(dir string, names []string) {
		for _, n := range names {
			p := filepath.Join(dir, n)
			if _, err := os.Stat(p); err == nil {
				files[n] = p
			}
		}
	}
	switch {
	case *from != "":
		addFrom(expand(*from), listbundle.Names())
	case *fetch:
		dir, err := os.MkdirTemp("", "listsign-")
		if err != nil {
			return err
		}
		defer func() { _ = os.RemoveAll(dir) }() // temp download folder
		for name, url := range sources {
			if err := download(url, filepath.Join(dir, name)); err != nil {
				return fmt.Errorf("%s: %w", name, err)
			}
		}
		addFrom(dir, listbundle.Names())
		if *ownDir != "" {
			addFrom(expand(*ownDir), own)
		}
	default: // -own-only
		addFrom(expand(*ownDir), own)
	}
	tmp := *out + ".tmp"
	f, err := os.Create(tmp) // #nosec G304 -- desktop tool: path the user gives
	if err != nil {
		return err
	}
	err = listbundle.Build(f, priv, files)
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		_ = os.Remove(tmp) // partial bundle
		return err
	}
	if err := os.Rename(tmp, *out); err != nil {
		return err
	}
	fmt.Printf("Wrote %s:\n", *out)
	for _, n := range listbundle.Names() {
		if _, ok := files[n]; ok {
			fmt.Printf("  %-20s %s\n", n, listbundle.FileVersion(filepath.Dir(files[n]), n))
		}
	}
	return nil
}

func download(url, dst string) error {
	c := &http.Client{Timeout: 2 * time.Minute}
	resp, err := c.Get(url)
	if err != nil {
		return err
	}
	defer func() { _ = resp.Body.Close() }()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	f, err := os.Create(dst) // #nosec G304 -- desktop tool: our own temp folder
	if err != nil {
		return err
	}
	n, err := io.Copy(f, io.LimitReader(resp.Body, listbundle.MaxBundle+1))
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err == nil && n > listbundle.MaxBundle {
		err = errors.New("file too large")
	}
	return err
}
