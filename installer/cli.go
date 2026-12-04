// Donut Client Installer.
//
// On Windows this is a small GUI program. With --silent (on any OS) it runs
// without a window, for scripts and for testing.
package main

import (
	"embed"
	"errors"
	"flag"
	"fmt"
	"io"
	"io/fs"
	"log"
	"os"
	"path/filepath"
	"strings"

	"donutclient/installer/core"
)

const appTitle = "Donut Client Installer"

// The files to install are compiled into the exe. installer/build.sh fills
// this folder; only a placeholder is committed.
//
//go:embed all:payload
var payloadFS embed.FS

func loadPayload() (*core.Payload, error) {
	sub, err := fs.Sub(payloadFS, "payload")
	if err != nil {
		return nil, err
	}
	return core.LoadPayload(sub)
}

type cliOptions struct {
	silent    bool
	uninstall bool
	shared    bool
	dir       string
}

func parseArgs(args []string) (cliOptions, error) {
	var o cliOptions
	for i, a := range args { // accept the NSIS-style /S that people try first
		if strings.EqualFold(a, "/S") || strings.EqualFold(a, "/silent") {
			args[i] = "--silent"
		}
	}
	fset := flag.NewFlagSet(appTitle, flag.ContinueOnError)
	fset.SetOutput(io.Discard)
	fset.BoolVar(&o.silent, "silent", false, "install without showing a window")
	fset.BoolVar(&o.uninstall, "uninstall", false, "with --silent: remove Donut Client instead of installing it")
	fset.BoolVar(&o.shared, "shared", false, "use the main Minecraft folder instead of a separate donutclient folder")
	fset.StringVar(&o.dir, "dir", "", "Minecraft folder (default: the launcher's standard location)")
	if err := fset.Parse(args); err != nil {
		return o, err
	}
	if fset.NArg() > 0 {
		return o, fmt.Errorf("unexpected argument %q", fset.Arg(0))
	}
	return o, nil
}

const usage = `Usage: DonutClientInstaller [--silent] [--uninstall] [--shared] [--dir <Minecraft folder>]

  (no options)   open the installer window
  --silent       install without a window (also: /S)
  --uninstall    with --silent: remove Donut Client
  --shared       install into the main Minecraft folder instead of a separate
                 "donutclient" folder inside it
  --dir <path>   Minecraft folder; defaults to the launcher's standard location
`

// runSilent performs an install or uninstall with no UI and returns the
// process exit code.
func runSilent(o cliOptions, out io.Writer) int {
	dir := o.dir
	if dir == "" {
		dir = core.DefaultMinecraftDir()
	}
	fail := func(err error) int {
		log.Printf("failed: %v", err)
		fmt.Fprintf(out, "Error: %s\n", explain(err))
		return 1
	}

	if o.uninstall {
		res, err := core.Uninstall(dir)
		if err != nil {
			return fail(err)
		}
		log.Printf("uninstalled from %s", dir)
		fmt.Fprintf(out, "Donut Client was removed from %s\n", dir)
		if res.KeptGameDir != "" {
			fmt.Fprintf(out, "Your worlds and settings were kept in %s\n", res.KeptGameDir)
		}
		return 0
	}

	payload, err := loadPayload()
	if err != nil {
		return fail(err)
	}
	res, err := core.Install(payload, core.Options{MinecraftDir: dir, Separate: !o.shared})
	if err != nil {
		return fail(err)
	}
	log.Printf("installed %s to %s (version %s)", payload.ModVersion, res.GameDir, res.VersionID)
	fmt.Fprintf(out, "Donut Client %s installed to %s\n", payload.ModVersion, res.GameDir)
	for _, w := range res.Warnings {
		fmt.Fprintf(out, "Note: %s\n", w)
	}
	fmt.Fprintf(out, "Open the Minecraft Launcher and pick the %q profile.\n", core.ProfileName)
	return 0
}

// explain turns an error into something a player can act on.
func explain(err error) string {
	switch {
	case errors.Is(err, core.ErrNoMinecraftDir):
		return "That Minecraft folder doesn't exist. Install Minecraft: Java Edition and run it once, or choose the folder where it keeps its data."
	case errors.Is(err, core.ErrNoLauncher):
		return "The Minecraft Launcher hasn't been set up in this folder yet. Open the Minecraft Launcher once and sign in, then try again."
	case errors.Is(err, core.ErrNotInstalled):
		return "Donut Client isn't installed in this folder."
	}
	return err.Error()
}

// setupLog sends log output to a file in the temp folder, where it can be
// found if something goes wrong on a machine we can't see.
func setupLog() {
	path := filepath.Join(os.TempDir(), "DonutClientInstaller.log")
	if st, err := os.Stat(path); err == nil && st.Size() > 256<<10 {
		os.Remove(path)
	}
	f, err := os.OpenFile(path, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o644)
	if err != nil {
		log.SetOutput(io.Discard)
		return
	}
	log.SetOutput(f)
}
