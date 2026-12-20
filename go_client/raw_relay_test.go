package main

import (
	"strings"
	"testing"
)

func TestRawRelayConfirmation(t *testing.T) {
	previous := serverAnswersKeepalive.Load()
	defer serverAnswersKeepalive.Store(previous)
	downlink := make(chan []byte, 1)
	for _, bad := range []string{"", "DENIED:device_mismatch", "unexpected", "E" + strings.Repeat("x", 19)} {
		if err := confirmRawRelay(&configConn{reply: bad}, "id", downlink); err == nil {
			t.Fatalf("accepted %q", bad)
		}
	}
	if err := confirmRawRelay(&configConn{reply: string([]byte{keepaliveByte})}, "id", downlink); err != nil || len(downlink) != 0 {
		t.Fatal("bad pong handling")
	}
	data := "\x45\x00\x00\x14" + strings.Repeat("\x00", 16)
	if err := confirmRawRelay(&configConn{reply: data}, "id", downlink); err != nil || len(downlink) != 1 {
		t.Fatal("lost early packet")
	}
	pkt := <-downlink
	defer putPktBuf(pkt)
	if string(pkt) != data {
		t.Fatal("corrupt early packet")
	}
}
