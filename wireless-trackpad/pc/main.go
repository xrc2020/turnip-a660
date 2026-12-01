// Wireless Trackpad - PC receiver
// Listens for the phone app on your Wi-Fi and turns its messages into
// mouse moves, clicks, scrolling, typing, media keys and game keys.
package main

import (
	"bufio"
	"crypto/rand"
	"fmt"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

const (
	discoveryPort = 50505 // UDP: phone asks "who is there?"
	controlPort   = 50506 // TCP: phone sends commands
	version       = "1.0"
)

var pin string

func main() {
	fmt.Println("==============================================")
	fmt.Println("   Wireless Trackpad - PC Receiver v" + version)
	fmt.Println("==============================================")

	pin = loadOrCreatePin()
	host, _ := os.Hostname()

	fmt.Println()
	fmt.Println("  PC name :", host)
	fmt.Println("  Your PIN:", pin)
	fmt.Println("  IP      :", strings.Join(localIPs(), ", "))
	fmt.Println()
	fmt.Println("  Open the app on your phone (same Wi-Fi).")
	fmt.Println("  Keep this window open. Close it to stop.")
	fmt.Println("----------------------------------------------")

	go discoveryServer(host)
	controlServer()
}

// ---------- PIN ----------

func configDir() string {
	if d, err := os.UserConfigDir(); err == nil {
		return filepath.Join(d, "WirelessTrackpad")
	}
	return "."
}

func loadOrCreatePin() string {
	dir := configDir()
	file := filepath.Join(dir, "pin.txt")
	if b, err := os.ReadFile(file); err == nil {
		p := strings.TrimSpace(string(b))
		if len(p) == 4 {
			return p
		}
	}
	n, _ := rand.Int(rand.Reader, big.NewInt(10000))
	p := fmt.Sprintf("%04d", n.Int64())
	_ = os.MkdirAll(dir, 0o755)
	_ = os.WriteFile(file, []byte(p), 0o644)
	return p
}

func localIPs() []string {
	var out []string
	addrs, _ := net.InterfaceAddrs()
	for _, a := range addrs {
		if ipn, ok := a.(*net.IPNet); ok && !ipn.IP.IsLoopback() && ipn.IP.To4() != nil {
			out = append(out, ipn.IP.String())
		}
	}
	return out
}

// ---------- Auto-detect ----------

func discoveryServer(host string) {
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{Port: discoveryPort})
	if err != nil {
		fmt.Println("[!] Auto-detect could not start:", err)
		return
	}
	buf := make([]byte, 256)
	for {
		n, from, err := conn.ReadFromUDP(buf)
		if err != nil {
			continue
		}
		if strings.TrimSpace(string(buf[:n])) == "TRACKPAD_DISCOVER" {
			reply := fmt.Sprintf("TRACKPAD_HERE|%s|%d", host, controlPort)
			_, _ = conn.WriteToUDP([]byte(reply), from)
		}
	}
}

// ---------- Commands ----------

func controlServer() {
	ln, err := net.Listen("tcp4", fmt.Sprintf(":%d", controlPort))
	if err != nil {
		fmt.Println("[!] Could not start:", err)
		fmt.Println("    Is another copy already running?")
		time.Sleep(10 * time.Second)
		os.Exit(1)
	}
	for {
		c, err := ln.Accept()
		if err != nil {
			continue
		}
		go handleClient(c)
	}
}

func handleClient(c net.Conn) {
	defer c.Close()
	if tc, ok := c.(*net.TCPConn); ok {
		_ = tc.SetNoDelay(true)
	}
	who := c.RemoteAddr().String()
	r := bufio.NewReaderSize(c, 4096)

	// First line must be the PIN.
	_ = c.SetReadDeadline(time.Now().Add(10 * time.Second))
	line, err := r.ReadString('\n')
	if err != nil {
		return
	}
	if strings.TrimSpace(line) != "AUTH "+pin {
		fmt.Fprint(c, "BAD\n")
		fmt.Println("[x] Wrong PIN from", who)
		return
	}
	fmt.Fprint(c, "OK\n")
	_ = c.SetReadDeadline(time.Time{})
	fmt.Println("[+] Phone connected:", who)

	held := map[string]bool{} // game keys / buttons held down
	defer func() {
		for k := range held { // release anything still held
			releaseHeld(k)
		}
		fmt.Println("[-] Phone disconnected:", who)
	}()

	for {
		_ = c.SetReadDeadline(time.Now().Add(30 * time.Second))
		line, err := r.ReadString('\n')
		if err != nil {
			return
		}
		handleCommand(strings.TrimRight(line, "\r\n"), held, c)
	}
}

func releaseHeld(k string) {
	if strings.HasPrefix(k, "btn:") {
		mouseButton(k[4:], false)
	} else {
		keyUpDown(k, false)
	}
}

// Protocol (one command per line):
//   M dx dy      move mouse
//   C L|R|M      click
//   D L|R|M      button down     U L|R|M  button up
//   S n          vertical wheel  H n      horizontal wheel
//   T text       type text
//   K combo      press key / combo, e.g. "enter", "ctrl+c", "alt+tab"
//   KD key       hold key down   KU key   release key
//   P            ping (keep-alive)
func handleCommand(line string, held map[string]bool, c net.Conn) {
	if line == "" {
		return
	}
	cmd, arg, _ := strings.Cut(line, " ")
	switch cmd {
	case "M":
		a := strings.Fields(arg)
		if len(a) == 2 {
			dx, _ := strconv.Atoi(a[0])
			dy, _ := strconv.Atoi(a[1])
			mouseMove(dx, dy)
		}
	case "C":
		mouseButton(arg, true)
		mouseButton(arg, false)
	case "D":
		mouseButton(arg, true)
		held["btn:"+arg] = true
	case "U":
		mouseButton(arg, false)
		delete(held, "btn:"+arg)
	case "S":
		n, _ := strconv.Atoi(arg)
		mouseWheel(n, false)
	case "H":
		n, _ := strconv.Atoi(arg)
		mouseWheel(n, true)
	case "T":
		typeText(arg)
	case "K":
		pressCombo(strings.ToLower(arg))
	case "KD":
		k := strings.ToLower(arg)
		if !held[k] {
			keyUpDown(k, true)
			held[k] = true
		}
	case "KU":
		k := strings.ToLower(arg)
		keyUpDown(k, false)
		delete(held, k)
	case "P":
		fmt.Fprint(c, "PONG\n")
	}
}

func pressCombo(combo string) {
	keys := strings.Split(combo, "+")
	for _, k := range keys {
		keyUpDown(strings.TrimSpace(k), true)
	}
	for i := len(keys) - 1; i >= 0; i-- {
		keyUpDown(strings.TrimSpace(keys[i]), false)
	}
}
