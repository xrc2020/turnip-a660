//go:build !windows

package main

import "fmt"

// Stand-ins so the receiver can be tested on non-Windows machines.
// They only print what would have happened.

func mouseMove(dx, dy int)              { fmt.Printf("move %d %d\n", dx, dy) }
func mouseButton(b string, down bool)   { fmt.Printf("button %s down=%v\n", b, down) }
func mouseWheel(n int, horizontal bool) { fmt.Printf("wheel %d horizontal=%v\n", n, horizontal) }
func typeText(s string)                 { fmt.Printf("type %q\n", s) }
func keyUpDown(name string, down bool)  { fmt.Printf("key %s down=%v\n", name, down) }
