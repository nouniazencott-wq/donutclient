//go:build windows

package main

import (
	"fmt"
	"io"
	"os"
	"runtime"

	"golang.org/x/sys/windows"
)

func main() {
	runtime.LockOSThread() // windows and their messages belong to one thread
	setupLog()

	o, err := parseArgs(os.Args[1:])
	if err != nil {
		if out := consoleOut(); out != io.Discard {
			fmt.Fprint(out, usage)
		} else {
			messageBox(0, usage, mbOK|mbIconInfo)
		}
		os.Exit(2)
	}
	if o.silent {
		os.Exit(runSilent(o, consoleOut()))
	}
	os.Exit(runWindow(o))
}

// consoleOut finds somewhere to print. A windowed program has no console of
// its own, so use redirected output if there is any, else borrow the console
// of the command prompt that started us.
func consoleOut() io.Writer {
	if t, err := windows.GetFileType(windows.Handle(os.Stdout.Fd())); err == nil && t != windows.FILE_TYPE_UNKNOWN {
		return os.Stdout
	}
	const attachParentProcess = ^uintptr(0)
	if call(pAttachConsole, attachParentProcess) != 0 {
		if f, err := os.OpenFile("CONOUT$", os.O_WRONLY, 0); err == nil {
			return f
		}
	}
	return io.Discard
}
