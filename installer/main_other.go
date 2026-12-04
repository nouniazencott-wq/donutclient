//go:build !windows

package main

import (
	"fmt"
	"os"
)

// The window is Windows-only. Elsewhere the installer works from the command
// line, which is mostly useful for trying the install logic during development.
func main() {
	setupLog()
	o, err := parseArgs(os.Args[1:])
	if err != nil {
		fmt.Fprint(os.Stderr, usage)
		os.Exit(2)
	}
	if !o.silent {
		fmt.Fprint(os.Stderr, "The installer window is only available on Windows; use --silent here.\n\n", usage)
		os.Exit(2)
	}
	os.Exit(runSilent(o, os.Stdout))
}
