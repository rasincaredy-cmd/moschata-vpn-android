package main

import (
	"os"
	"testing"
)

func TestRawLinkRequiresAttachedTun(t *testing.T) {
	d := &Dispatcher{ready: make(chan struct{})}
	d.confirmRawLink()
	if d.rawConfirmed.Load() {
		t.Fatal("relay alone should not confirm the VPN")
	}
	f, err := os.CreateTemp(t.TempDir(), "fake-tun")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	d.AttachTUN(f)
	if d.rawConfirmed.Load() {
		t.Fatal("handing off a descriptor is not a reply")
	}
	d.confirmRawLink()
	if !d.rawConfirmed.Load() {
		t.Fatal("missing confirmation")
	}
	other := &Dispatcher{ready: make(chan struct{})}
	close(other.ready)
	other.confirmRawLink()
	if other.rawConfirmed.Load() {
		t.Fatal("non-raw dispatcher marked ready")
	}
}
