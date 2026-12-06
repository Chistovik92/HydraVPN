package hydrawdtt

import (
	"context"
	"io"
	"strings"
	"testing"
	"time"
)

// reset — останавливает клиента и подменяет запуск заглушкой до конца теста.
func reset(t *testing.T, f func(ctx context.Context, args []string, out io.Writer) int) {
	t.Helper()
	Stop()
	old := run
	run = f
	t.Cleanup(func() { Stop(); run = old })
}

func TestCheckSocksOnLoopback(t *testing.T) {
	ok := []string{"-mode", "socks", "-socks", "127.0.0.1:10812"}
	if err := checkSocksOnLoopback(ok); err != nil {
		t.Fatalf("valid args rejected: %v", err)
	}
	for _, c := range [][2]string{
		{"-mode", "vpn"},
		{"-socks", "0.0.0.0:1080"},
		{"-socks", "1080"},
		{"-socks", ""},
	} {
		args := append([]string{"-mode", "socks", "-socks", "127.0.0.1:10812"}, c[0], c[1]) // повторённый флаг — последний
		if err := checkSocksOnLoopback(args); err == nil {
			t.Errorf("%v: expected error", c)
		}
	}
}

func TestParseArgs(t *testing.T) {
	args, err := parseArgs(`["-mode","socks"]`)
	if err != nil || len(args) != 2 {
		t.Fatalf("parseArgs = %v, %v", args, err)
	}
	if _, err := parseArgs(`[]`); err == nil {
		t.Fatal("empty list accepted")
	}
	if _, err := parseArgs(`{"a":1}`); err == nil {
		t.Fatal("object accepted")
	}
}

// RealRunFailsFast: настоящий клиент (пакет wdtt) без -peer завершается сразу с кодом 1 — Start возвращает ошибку
// с причиной из журнала, а не ждёт таймаут.
func TestRealRunFailsFast(t *testing.T) {
	reset(t, realRun)
	start := time.Now()
	err := Start(`["-mode","socks","-socks","127.0.0.1:10812"]`, 10_000)
	if err == nil || !strings.Contains(err.Error(), "need -peer") {
		t.Fatalf("err = %v", err)
	}
	if time.Since(start) > 5*time.Second {
		t.Fatalf("Start waited %v", time.Since(start))
	}
	if IsRunning() {
		t.Fatal("client still running after failed start")
	}
}

// StubReadyThenStop: заглушка пишет строку готовности — Start возвращает nil, IsReady истинно, Stop останавливает.
func TestStubReadyThenStop(t *testing.T) {
	stopped := make(chan struct{})
	reset(t, func(ctx context.Context, args []string, out io.Writer) int {
		io.WriteString(out, "2026/12/06 12:00:00.000000 [SOCKS] listening 127.0.0.1:10812\n")
		<-ctx.Done()
		close(stopped)
		return 0
	})
	if err := Start(`["-mode","socks","-socks","127.0.0.1:10812"]`, 5_000); err != nil {
		t.Fatalf("Start: %v", err)
	}
	if !IsRunning() || !IsReady() {
		t.Fatal("client should be running and ready")
	}
	Stop()
	select {
	case <-stopped:
	case <-time.After(2 * time.Second):
		t.Fatal("Stop did not cancel the client")
	}
	if IsRunning() || IsReady() {
		t.Fatal("client still running after Stop")
	}
}

// StubNeverReady: заглушка молчит — Start останавливает её по таймауту с ошибкой.
func TestStubNeverReady(t *testing.T) {
	reset(t, func(ctx context.Context, args []string, out io.Writer) int {
		<-ctx.Done()
		return 0
	})
	err := Start(`["-mode","socks","-socks","127.0.0.1:10812"]`, 1_000)
	if err == nil || !strings.Contains(err.Error(), "не открыл SOCKS5") {
		t.Fatalf("err = %v", err)
	}
	if IsRunning() {
		t.Fatal("client still running after timeout")
	}
}

func TestStartRejectsNonSocks(t *testing.T) {
	err := Start(`["-mode","vpn"]`, 5_000)
	if err == nil || !strings.Contains(err.Error(), "-mode socks") {
		t.Fatalf("err = %v", err)
	}
}
