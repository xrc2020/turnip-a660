//go:build windows

package main

import (
	"syscall"
	"unicode/utf16"
	"unsafe"
)

var (
	user32         = syscall.NewLazyDLL("user32.dll")
	procSendInput  = user32.NewProc("SendInput")
	procMapVirtKey = user32.NewProc("MapVirtualKeyW")
)

const (
	inputMouse    = 0
	inputKeyboard = 1

	mouseMoveF   = 0x0001
	mouseLDown   = 0x0002
	mouseLUp     = 0x0004
	mouseRDown   = 0x0008
	mouseRUp     = 0x0010
	mouseMDown   = 0x0020
	mouseMUp     = 0x0040
	mouseWheelF  = 0x0800
	mouseHWheelF = 0x1000

	keyExtended = 0x0001
	keyUp       = 0x0002
	keyUnicode  = 0x0004
	keyScancode = 0x0008
)

// 64-bit Windows INPUT struct is 40 bytes: type(4) + pad(4) + union(32).
type mouseInputT struct {
	typ   uint32
	_     uint32
	dx    int32
	dy    int32
	data  uint32
	flags uint32
	time  uint32
	_     uint32
	extra uintptr
}

type keyInputT struct {
	typ   uint32
	_     uint32
	vk    uint16
	scan  uint16
	flags uint32
	time  uint32
	_     uint32
	extra uintptr
	_     [8]byte
}

func sendMouse(dx, dy int32, data, flags uint32) {
	in := mouseInputT{typ: inputMouse, dx: dx, dy: dy, data: data, flags: flags}
	procSendInput.Call(1, uintptr(unsafe.Pointer(&in)), unsafe.Sizeof(in))
}

func sendKey(vk, scan uint16, flags uint32) {
	in := keyInputT{typ: inputKeyboard, vk: vk, scan: scan, flags: flags}
	procSendInput.Call(1, uintptr(unsafe.Pointer(&in)), unsafe.Sizeof(in))
}

func mouseMove(dx, dy int) { sendMouse(int32(dx), int32(dy), 0, mouseMoveF) }

func mouseButton(b string, down bool) {
	var f uint32
	switch b {
	case "R":
		f = mouseRUp
		if down {
			f = mouseRDown
		}
	case "M":
		f = mouseMUp
		if down {
			f = mouseMDown
		}
	default:
		f = mouseLUp
		if down {
			f = mouseLDown
		}
	}
	sendMouse(0, 0, 0, f)
}

func mouseWheel(n int, horizontal bool) {
	f := uint32(mouseWheelF)
	if horizontal {
		f = mouseHWheelF
	}
	sendMouse(0, 0, uint32(int32(n)), f)
}

func typeText(s string) {
	for _, u := range utf16.Encode([]rune(s)) {
		if u == '\n' {
			pressCombo("enter")
			continue
		}
		sendKey(0, u, keyUnicode)
		sendKey(0, u, keyUnicode|keyUp)
	}
}

func keyUpDown(name string, down bool) {
	vk, ok := keyNames[name]
	if !ok {
		return
	}
	var flags uint32
	if !down {
		flags |= keyUp
	}
	if extendedKeys[vk] {
		flags |= keyExtended
	}
	// Media / Windows keys: send the virtual key.
	// Normal keys: send the hardware scan code so games see them too.
	if vk >= 0xA6 && vk <= 0xB7 || vk == 0x5B {
		sendKey(vk, 0, flags)
		return
	}
	scan, _, _ := procMapVirtKey.Call(uintptr(vk), 0)
	if scan == 0 {
		sendKey(vk, 0, flags)
		return
	}
	sendKey(vk, uint16(scan), flags|keyScancode)
}

var extendedKeys = map[uint16]bool{
	0x21: true, 0x22: true, 0x23: true, 0x24: true, // pgup pgdn end home
	0x25: true, 0x26: true, 0x27: true, 0x28: true, // arrows
	0x2D: true, 0x2E: true, // insert delete
	0xA3: true, 0xA5: true, // right ctrl, right alt
}

var keyNames = func() map[string]uint16 {
	m := map[string]uint16{
		"backspace": 0x08, "tab": 0x09, "enter": 0x0D, "shift": 0xA0, "ctrl": 0xA2,
		"alt": 0xA4, "pause": 0x13, "capslock": 0x14, "esc": 0x1B, "space": 0x20,
		"pgup": 0x21, "pgdn": 0x22, "end": 0x23, "home": 0x24,
		"left": 0x25, "up": 0x26, "right": 0x27, "down": 0x28,
		"printscreen": 0x2C, "insert": 0x2D, "delete": 0x2E, "win": 0x5B,
		"rshift": 0xA1, "rctrl": 0xA3, "ralt": 0xA5,
		"volmute": 0xAD, "voldown": 0xAE, "volup": 0xAF,
		"next": 0xB0, "prev": 0xB1, "stop": 0xB2, "playpause": 0xB3,
		"browserback": 0xA6, "browserforward": 0xA7,
		";": 0xBA, "=": 0xBB, ",": 0xBC, "-": 0xBD, ".": 0xBE, "/": 0xBF, "`": 0xC0,
		"[": 0xDB, "\\": 0xDC, "]": 0xDD, "'": 0xDE,
	}
	for c := 'a'; c <= 'z'; c++ {
		m[string(c)] = uint16(c - 'a' + 'A')
	}
	for c := '0'; c <= '9'; c++ {
		m[string(c)] = uint16(c)
	}
	for i := 1; i <= 12; i++ {
		m["f"+itoa(i)] = uint16(0x70 + i - 1)
	}
	m["escape"] = m["esc"]
	m["return"] = m["enter"]
	m["del"] = m["delete"]
	m["control"] = m["ctrl"]
	return m
}()

func itoa(i int) string {
	if i < 10 {
		return string(rune('0' + i))
	}
	return "1" + string(rune('0'+i-10))
}
