package main

import (
	"context"
	"errors"
	"net"
	"strings"
	"testing"
	"time"
)

// Simulate a relay which allocated successfully but lost the first reply.
func TestConfigGateLostRawReply(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
	defer cancel()
	output := make(chan string, 1)
	g := newConfigGate(output)
	first, dropped := net.Pipe()
	defer first.Close()
	defer dropped.Close()
	_ = dropped.SetDeadline(time.Now().Add(5 * time.Second))
	result := make(chan error, 1)
	go func() { _, err := g.authenticate(ctx, first, true, "", "id", "pw"); result <- err }()
	buf := make([]byte, 128)
	if n, err := dropped.Read(buf); err != nil || string(buf[:n]) != "GETCONF_RAW:id|pw" {
		t.Fatalf("first request: %q, %v", buf[:n], err)
	}
	second := &configConn{reply: "RAWCONF:10.70.0.2|1.1.1.1|1280"}
	if configured, err := g.authenticate(ctx, second, true, "", "id", "pw"); !configured || err != nil {
		t.Fatal(err)
	}
	if err := <-result; err == nil {
		t.Fatal("lost request reported success")
	}
	if len(output) != 1 || <-output != second.reply {
		t.Fatal("missing replacement config")
	}
	third := &configConn{}
	if configured, err := g.authenticate(ctx, third, true, "", "id", "pw"); configured || err != nil || third.request != "AUTH:id|pw" {
		t.Fatalf("unexpected additional request: %s, %v", third.request, err)
	}
}

type configConn struct {
	net.Conn
	request, reply string
}

func (c *configConn) Write(b []byte) (int, error)     { c.request = string(b); return len(b), nil }
func (c *configConn) SetReadDeadline(time.Time) error { return nil }
func (c *configConn) Read(b []byte) (int, error)      { return copy(b, c.reply), nil }

func TestConfigGateRetryAndDenied(t *testing.T) {
	ctx := context.Background()
	out := make(chan string, 1)
	g := newConfigGate(out)
	if _, err := g.authenticate(ctx, &configConn{reply: "NOCONF"}, false, "9000", "id", "pw"); err == nil {
		t.Fatal("empty config accepted")
	}
	wg := &configConn{reply: "[Interface]"}
	if _, err := g.authenticate(ctx, wg, false, "9000", "id", "pw"); err != nil || wg.request != "GETCONF:9000|id|pw" || len(out) != 1 || <-out != wg.reply {
		t.Fatalf("WG retry: %v", err)
	}
	g = newConfigGate(out)
	_, err := g.authenticate(ctx, &configConn{reply: "DENIED:expired"}, true, "", "id", "pw")
	if err == nil || !strings.Contains(err.Error(), "FATAL_AUTH") {
		t.Fatalf("missing denial: %v", err)
	}
	blocked := &configConn{}
	if _, err = g.authenticate(ctx, blocked, true, "", "id", "pw"); !errors.Is(err, errConfigDenied) || blocked.request != "" || len(out) != 0 {
		t.Fatal("retried denied credentials")
	}
}

func TestConfigGateCancelWhileWaiting(t *testing.T) {
	g := newConfigGate(make(chan string, 1))
	<-g.slot
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := g.authenticate(ctx, &configConn{}, true, "", "id", "pw"); !errors.Is(err, context.Canceled) {
		t.Fatal(err)
	}
}

// A failed group must not reserve configuration requests for the lifetime
// of its connections. Simulate a full group returning no configuration.
func TestConfigGateSurvivesFailedGroup(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	out := make(chan string, 1)
	g := newConfigGate(out)
	for i := 0; i < 9; i++ {
		conn := &configConn{reply: "NOCONF"}
		ok, err := g.authenticate(ctx, conn, true, "", "id", "pw")
		if ok || err == nil || conn.request != "GETCONF_RAW:id|pw" || len(out) != 0 {
			t.Fatalf("request %d lost ownership or published an invalid config", i)
		}
	}
	const workers = 18
	results := make(chan bool, workers)
	for i := 0; i < workers; i++ {
		go func() {
			conn := &configConn{reply: "RAWCONF:10.70.0.2|1.1.1.1|1280"}
			ok, err := g.authenticate(ctx, conn, true, "", "id", "pw")
			if err != nil || (ok && conn.request != "GETCONF_RAW:id|pw") || (!ok && conn.request != "AUTH:id|pw") {
				t.Errorf("wrong relay assignment: %q, %v", conn.request, err)
			}
			results <- ok
		}()
	}
	configured := 0
	for i := 0; i < workers; i++ {
		if <-results {
			configured++
		}
	}
	if configured != 1 || len(out) != 1 {
		t.Fatalf("got %d config owners, %d configs", configured, len(out))
	}
}
