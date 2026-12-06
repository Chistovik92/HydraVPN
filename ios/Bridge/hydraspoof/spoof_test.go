package hydraspoof

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"reflect"
	"strconv"
	"strings"
	"testing"
	"time"
)

// argsJSON собирает аргументы команды в JSON-массив, каким его передаёт Swift.
func argsJSON(args ...string) string {
	s := "["
	for i, a := range args {
		if i > 0 {
			s += ","
		}
		s += strconv.Quote(a)
	}
	return s + "]"
}

// socksArgs — аргументы команды для socks5-прокси на порту port, как их
// собирает DpiArgs.build на движке SpoofDPI.
func socksArgs(port int) string {
	return argsJSON("--app-mode", "socks5", "--no-tui", "--clean",
		"--listen-addr", fmt.Sprintf("127.0.0.1:%d", port),
		"--desync-tls-split-mode", "chunk:10", "--desync-tls-disorder")
}

// freePort — порт петли, который был свободен мгновение назад.
func freePort(t *testing.T) int {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	requireNoError(t, err)
	port := ln.Addr().(*net.TCPAddr).Port
	requireNoError(t, ln.Close())
	return port
}

func portClosed(port int) bool {
	c, err := net.DialTimeout("tcp", "127.0.0.1:"+strconv.Itoa(port), 200*time.Millisecond)
	if err == nil {
		_ = c.Close()
		return false
	}
	return true
}

func requireNoError(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatalf("неожиданная ошибка: %v", err)
	}
}

func requireError(t *testing.T, err error) {
	t.Helper()
	if err == nil {
		t.Fatal("ожидалась ошибка, а её нет")
	}
}

func assertEqual(t *testing.T, want, got any, note ...any) {
	t.Helper()
	if !reflect.DeepEqual(want, got) {
		t.Fatalf("не равно%v:\n  ожидалось: %v\n  получено:   %v", note, want, got)
	}
}

func assertContains(t *testing.T, s, sub string) {
	t.Helper()
	if !strings.Contains(s, sub) {
		t.Fatalf("нет подстроки %q в:\n%s", sub, s)
	}
}

func assertNotContains(t *testing.T, s, sub string) {
	t.Helper()
	if strings.Contains(s, sub) {
		t.Fatalf("есть подстрока %q там, где её быть не должно:\n%s", sub, s)
	}
}

// start запускает сервер и останавливает его в конце теста.
func start(t *testing.T, port int) {
	t.Helper()
	requireNoError(t, Start(socksArgs(port), 5000))
	t.Cleanup(Stop)
}

// stubRun подменяет запуск сервера до конца теста: f получает контекст
// запуска и onListen сервера.
func stubRun(t *testing.T, f func(ctx context.Context, onListen func(string)) error) {
	t.Helper()
	old := run
	run = func(ctx context.Context, _ []string, _ io.Writer, onListen func(string)) error {
		return f(ctx, onListen)
	}
	t.Cleanup(func() { run = old })
}

func TestStartStop(t *testing.T) {
	port := freePort(t)
	start(t, port)
	assertEqual(t, true, IsRunning())
	assertContains(t, Logs(), "server started on 127.0.0.1:"+strconv.Itoa(port))

	Stop()
	assertEqual(t, false, IsRunning())
	assertEqual(t, true, portClosed(port), "порт закрыт сразу после Stop")

	// Порт освобождается сразу: тот же адрес запускается снова.
	requireNoError(t, Start(socksArgs(port), 5000))
	assertEqual(t, true, IsRunning())
	Stop()
	assertEqual(t, false, IsRunning())
	Stop() // повторная остановка ничего не делает
}

// IsRunning не забирает результат запуска: Stop после него не ждёт впустую.
func TestIsRunningKeepsTheResult(t *testing.T) {
	start(t, freePort(t))
	for i := 0; i < 3; i++ {
		assertEqual(t, true, IsRunning())
	}
	t0 := time.Now()
	Stop()
	assertEqual(t, true, time.Since(t0) < time.Second, "Stop после IsRunning не ждёт таймаута")
	assertEqual(t, false, IsRunning())
}

func TestStartReplacesRunningServer(t *testing.T) {
	a, b := freePort(t), freePort(t)
	start(t, a)
	// Второй запуск останавливает первый: в процессе один сервер.
	requireNoError(t, Start(socksArgs(b), 5000))
	assertEqual(t, true, IsRunning())
	assertEqual(t, true, portClosed(a))
	assertContains(t, Logs(), "server started on 127.0.0.1:"+strconv.Itoa(b))
	assertNotContains(t, Logs(), strconv.Itoa(a))
	Stop()
}

// Адрес уже занят другим прослушивателем: запуск заканчивается ошибкой, а не
// успехом — порту отвечает чужой прослушиватель, и подключение к нему ничего
// не доказывает.
func TestStartPortTaken(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	requireNoError(t, err)
	defer ln.Close()
	port := ln.Addr().(*net.TCPAddr).Port

	err = Start(socksArgs(port), 5000)
	requireError(t, err)
	assertContains(t, err.Error(), "spoofdpi:")
	assertContains(t, err.Error(), "start:")
	assertEqual(t, false, IsRunning())
}

// Соединение через запущенный сервер доходит до цели и обратно. Цель —
// эхо-сервер на петле: сеть для этого не нужна.
func TestStartProxiesConnection(t *testing.T) {
	target, err := net.Listen("tcp", "127.0.0.1:0")
	requireNoError(t, err)
	defer target.Close()
	go func() {
		for {
			c, err := target.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				_, _ = io.Copy(c, c)
			}(c)
		}
	}()
	targetPort := target.Addr().(*net.TCPAddr).Port

	port := freePort(t)
	start(t, port)

	c, err := net.DialTimeout("tcp", "127.0.0.1:"+strconv.Itoa(port), 2*time.Second)
	requireNoError(t, err)
	defer c.Close()
	requireNoError(t, c.SetDeadline(time.Now().Add(10*time.Second)))

	// Приветствие без аутентификации.
	_, err = c.Write([]byte{5, 1, 0})
	requireNoError(t, err)
	rep := make([]byte, 2)
	_, err = io.ReadFull(c, rep)
	requireNoError(t, err)
	assertEqual(t, []byte{5, 0}, rep)

	// CONNECT к адресу петли (ATYP 1).
	req := []byte{5, 1, 0, 1, 127, 0, 0, 1, byte(targetPort >> 8), byte(targetPort)}
	_, err = c.Write(req)
	requireNoError(t, err)
	head := make([]byte, 4)
	_, err = io.ReadFull(c, head)
	requireNoError(t, err)
	assertEqual(t, byte(0), head[1], "ответ CONNECT")
	switch head[3] {
	case 1:
		_, err = io.ReadFull(c, make([]byte, 6))
	case 4:
		_, err = io.ReadFull(c, make([]byte, 18))
	default:
		_, err = io.ReadFull(c, make([]byte, 2))
	}
	requireNoError(t, err)

	payload := []byte("ping through spoofdpi\n")
	_, err = c.Write(payload)
	requireNoError(t, err)
	echo := make([]byte, len(payload))
	_, err = io.ReadFull(c, echo)
	requireNoError(t, err)
	assertEqual(t, payload, echo)
}

// Неправильные аргументы — ошибка запуска, сервер не стартует: что бы ни
// пришло из ссылки или профиля, в расширении не окажется прокси, доступного
// извне, и не переключится режим движка.
func TestStartBadArguments(t *testing.T) {
	cases := map[string]struct {
		args string
		want string
	}{
		"not json":    {args: `not json`, want: "arguments"},
		"not array":   {args: `{"a":1}`, want: "arguments"},
		"empty":       {args: `[]`, want: "arguments: none"},
		"no app-mode": {args: argsJSON("--no-tui", "--clean"), want: "только как socks5"},
		"http mode":   {args: argsJSON("--app-mode", "http", "--listen-addr", "127.0.0.1:10882"), want: "только как socks5"},
		"tun mode":    {args: argsJSON("--app-mode", "tun", "--listen-addr", "127.0.0.1:10882"), want: "только как socks5"},
		"no listen":   {args: argsJSON("--app-mode", "socks5"), want: "адрес:порт"},
		"no port":     {args: argsJSON("--app-mode", "socks5", "--listen-addr", "127.0.0.1"), want: "адрес:порт"},
		"all ifaces":  {args: argsJSON("--app-mode", "socks5", "--listen-addr", ":10882"), want: "на петле"},
		"any address": {args: argsJSON("--app-mode", "socks5", "--listen-addr", "0.0.0.0:10882"), want: "на петле"},
		"lan address": {args: argsJSON("--app-mode", "socks5", "--listen-addr", "192.168.1.2:10882"), want: "на петле"},
		"hostname":    {args: argsJSON("--app-mode", "socks5", "--listen-addr", "localhost:10882"), want: "на петле"},
		"unknown flag": {
			args: argsJSON("--app-mode", "socks5", "--listen-addr", "127.0.0.1:10897", "--no-such-flag"),
			want: "not defined",
		},
		"fake flag": {
			args: argsJSON("--app-mode", "socks5", "--listen-addr", "127.0.0.1:10897", "--desync-tls-fake", "1"),
			want: "not defined",
		},
		"version": {args: argsJSON("--version"), want: "только как socks5"},
	}
	for name, tc := range cases {
		t.Run(name, func(t *testing.T) {
			err := Start(tc.args, 5000)
			requireError(t, err)
			assertContains(t, err.Error(), "spoofdpi:")
			assertContains(t, err.Error(), tc.want)
			assertEqual(t, false, IsRunning())
		})
	}
}

// Ожидание готовности — на заглушках, без зависимости от таймингов сервера.

// Сервер не начинает слушать за waitMillis: запуск останавливается и
// возвращает ошибку с адресом.
func TestStartTimesOut(t *testing.T) {
	stubRun(t, func(ctx context.Context, _ func(string)) error {
		<-ctx.Done() // не слушает, ждёт остановки
		return ctx.Err()
	})
	err := Start(socksArgs(10897), 1000)
	requireError(t, err)
	assertContains(t, err.Error(), "127.0.0.1:10897 не начал слушать за 1000 мс")
	assertEqual(t, false, IsRunning())
}

// Запуск вернул ошибку до того, как сервер начал слушать.
func TestStartFailsBeforeListening(t *testing.T) {
	stubRun(t, func(context.Context, func(string)) error { return errors.New("boom") })
	err := Start(socksArgs(10897), 5000)
	requireError(t, err)
	assertContains(t, err.Error(), "spoofdpi: boom")
	assertEqual(t, false, IsRunning())
}

// Запуск вернулся без ошибки, так и не начав слушать.
func TestStartEndsBeforeListening(t *testing.T) {
	stubRun(t, func(context.Context, func(string)) error { return nil })
	err := Start(socksArgs(10897), 5000)
	requireError(t, err)
	assertContains(t, err.Error(), "остановился до открытия порта")
	assertEqual(t, false, IsRunning())
}

// Сервер сообщил адрес: Start возвращает успех, сервер считается запущенным
// до остановки.
func TestStartIsReadyOnListen(t *testing.T) {
	stubRun(t, func(ctx context.Context, onListen func(string)) error {
		onListen("127.0.0.1:10897")
		<-ctx.Done()
		return nil
	})
	requireNoError(t, Start(socksArgs(10897), 5000))
	assertEqual(t, true, IsRunning())
	Stop()
	assertEqual(t, false, IsRunning())
}

func TestFlagValue(t *testing.T) {
	args := []string{"--app-mode", "socks5", "--listen-addr", "127.0.0.1:1", "--listen-addr", "127.0.0.1:2"}
	assertEqual(t, "socks5", flagValue(args, "--app-mode"))
	assertEqual(t, "127.0.0.1:2", flagValue(args, "--listen-addr"), "повторённый флаг берётся последним")
	assertEqual(t, "", flagValue(args, "--no-such-flag"))
	assertEqual(t, "", flagValue([]string{"--listen-addr"}, "--listen-addr"), "флаг без значения")
	assertEqual(t, "", flagValue(nil, "--listen-addr"))
}

func TestLogRingKeepsTail(t *testing.T) {
	clearLog()
	chunk := bytes.Repeat([]byte("0123456789abcdef"), 64) // 1 КБ
	for i := 0; i < 17; i++ {
		n, err := logRing{}.Write(chunk)
		requireNoError(t, err)
		assertEqual(t, len(chunk), n)
	}
	assertEqual(t, logLimit, len(log))
	assertEqual(t, chunk, log[len(log)-len(chunk):], "остались последние байты")
	assertEqual(t, string(log), Logs())

	clearLog()
	assertEqual(t, "", Logs())

	// Хвост журнала — до трёх последних непустых строк, в исходном порядке.
	_, _ = logRing{}.Write([]byte("INF one\n\nWRN two\nERR three\n"))
	assertEqual(t, " (INF one · WRN two · ERR three)", logTail())
}

func TestRunError(t *testing.T) {
	clearLog()
	_, _ = logRing{}.Write([]byte("WRN something broke\n"))
	err := runError(fmt.Errorf("boom"))
	requireError(t, err)
	assertEqual(t, "spoofdpi: boom (WRN something broke)", err.Error())

	err = runError(nil)
	requireError(t, err)
	assertContains(t, err.Error(), "остановился до открытия порта")

	clearLog()
	assertEqual(t, "spoofdpi: boom", runError(fmt.Errorf("boom")).Error(), "без журнала — без хвоста")
}
