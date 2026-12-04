//go:build windows

package main

// The installer window. Everything is drawn by hand: shapes go through the
// gfx rasterizer straight into the window's back buffer, text goes through
// GDI on top. There are no child controls, so "widgets" are just rectangles
// that are hit-tested on mouse events.
//
// All layout numbers are in logical pixels (96 DPI) and scaled at draw time.

import (
	"fmt"
	"log"
	"math"
	"sync"
	"unsafe"

	"donutclient/installer/core"
	"donutclient/installer/gfx"

	"golang.org/x/sys/windows"
)

const (
	winW, winH  = 640.0, 492.0
	windowClass = "DonutClientInstaller"
	windowStyle = wsCaption | wsSysMenu | wsMinimizeBox
	workTimer   = 1
)

var (
	colBG      = gfx.RGB(0x15131B)
	colCard    = gfx.RGB(0x1D1A26)
	colField   = gfx.RGB(0x191620)
	colBorder  = gfx.RGB(0x2D2939)
	colText    = gfx.RGB(0xF5F2FA)
	colMuted   = gfx.RGB(0xA09AB0)
	colFaint   = gfx.RGB(0x7F7990)
	colBtn     = gfx.RGB(0x2A2636)
	colBtnHot  = gfx.RGB(0x383347)
	colGreen   = gfx.RGB(0x5BE38F)
	colRed     = gfx.RGB(0xFF9090)
	colAmber   = gfx.RGB(0xFFC46B)
	colCyan    = gfx.RGB(0x6FE3FF)
	colYellow  = gfx.RGB(0xFFE066)
	colMint    = gfx.RGB(0x8CF5A7)
	colPurple  = gfx.RGB(0x7B5CFF)
	colPrimTop = gfx.RGB(0xFF74B2)
	colPrimBot = gfx.RGB(0xEF4590)
)

type rect struct{ x, y, w, h float64 }

func (r rect) contains(x, y float64) bool {
	return x >= r.x && x < r.x+r.w && y >= r.y && y < r.y+r.h
}

// Fixed layout, in logical pixels.
var (
	rPanel     = rect{32, 142, 576, 254}
	rPath      = rect{32, 300, 468, 40}
	rBrowse    = rect{512, 300, 96, 40}
	rCheckRow  = rect{32, 352, 576, 44}
	rSecondary = rect{334, 428, 112, 42}
	rPrimary   = rect{458, 428, 150, 42}
)

type widget int

const (
	wNone widget = iota
	wBrowse
	wCheck
	wPrimary
	wSecondary
)

type page int

const (
	pageSetup page = iota
	pageDone
)

type tone int

const (
	toneMuted tone = iota
	toneGood
	toneWarn
	toneError
)

// work is the state shared with the goroutine doing an install or uninstall.
type work struct {
	mu        sync.Mutex
	target    float64 // progress reported by the worker, 0..1
	step      string
	done      bool
	err       error
	install   *core.Result
	uninstall *core.UninstallResult
}

type fontKey struct {
	tenths int // logical size ×10
	weight int
}

type textOp struct {
	s      string
	font   uintptr
	color  gfx.Color
	rc     winRect
	format uint32
}

type app struct {
	hwnd  uintptr
	scale float64 // device pixels per logical pixel

	// Back buffer: a DIB section we can both write pixels into and hand to GDI.
	memDC, dib, oldBmp uintptr
	bufW, bufH         int
	canvas             *gfx.Canvas
	fonts              map[fontKey]uintptr
	texts              []textOp

	payload   *core.Payload
	mcDir     string
	separate  bool
	installed *core.State // what's already in mcDir, if anything

	page       page
	busy       bool
	uninstall  bool // the running/last job was an uninstall
	work       *work
	shown      float64 // progress as drawn; eases toward work.target
	status     string
	statusTone tone
	result     *core.Result

	hover, pressed          widget
	tracking                bool
	cursorArrow, cursorHand uintptr
}

var theApp *app

func runWindow(o cliOptions) int {
	call(pCoInitializeEx, 0, coinitApartment) // the folder picker needs COM

	payload, err := loadPayload()
	if err != nil {
		log.Printf("payload: %v", err)
		messageBox(0, err.Error(), mbOK|mbIconError)
		return 1
	}
	a := &app{
		payload:     payload,
		mcDir:       o.dir,
		separate:    !o.shared,
		fonts:       map[fontKey]uintptr{},
		cursorArrow: call(pLoadCursorW, 0, idcArrow),
		cursorHand:  call(pLoadCursorW, 0, idcHand),
	}
	if a.mcDir == "" {
		a.mcDir = core.DefaultMinecraftDir()
	}
	a.reloadState()
	if a.installed != nil && !o.shared {
		a.separate = a.installed.Separate
	}
	theApp = a

	inst := call(pGetModuleHandleW, 0)
	class := utf16(windowClass)
	icon := func(cx, cy uintptr) uintptr {
		return call(pLoadImageW, inst, 1, imageIcon,
			call(pGetSystemMetrics, cx), call(pGetSystemMetrics, cy), lrShared)
	}
	wc := wndClassEx{
		WndProc:   windows.NewCallback(wndProc),
		Instance:  inst,
		Icon:      icon(smCxIcon, smCyIcon),
		IconSm:    icon(smCxSmIcon, smCySmIcon),
		Cursor:    a.cursorArrow,
		ClassName: class,
	}
	wc.Size = uint32(unsafe.Sizeof(wc))
	if call(pRegisterClassExW, uintptr(unsafe.Pointer(&wc))) == 0 {
		messageBox(0, "Couldn't create the installer window.", mbOK|mbIconError)
		return 1
	}

	dpi := systemDPI()
	a.scale = float64(dpi) / 96
	w, h := windowSize(dpi)
	var area winRect
	call(pSystemParametersInfoW, spiGetWorkArea, 0, uintptr(unsafe.Pointer(&area)), 0)
	x := area.Left + (area.Right-area.Left-w)/2
	y := area.Top + (area.Bottom-area.Top-h)/2
	hwnd := call(pCreateWindowExW, 0, uintptr(unsafe.Pointer(class)), uintptr(unsafe.Pointer(utf16(appTitle))),
		windowStyle, uintptr(x), uintptr(y), uintptr(w), uintptr(h), 0, 0, inst, 0)
	if hwnd == 0 {
		messageBox(0, "Couldn't create the installer window.", mbOK|mbIconError)
		return 1
	}
	a.hwnd = hwnd

	// The window may have opened on a monitor with a different scale.
	if available(pGetDpiForWindow) {
		if d := uint32(call(pGetDpiForWindow, hwnd)); d != 0 && d != dpi {
			a.scale = float64(d) / 96
			w, h = windowSize(d)
			call(pSetWindowPos, hwnd, 0, uintptr(x), uintptr(y), uintptr(w), uintptr(h), swpNoZOrder|swpNoActivate)
		}
	}
	// Dark title bar to match the window (Windows 10 20H1+ and 11; ignored elsewhere).
	if available(pDwmSetWindowAttribute) {
		on := int32(1)
		if int32(call(pDwmSetWindowAttribute, hwnd, dwmwaDarkMode, uintptr(unsafe.Pointer(&on)), 4)) < 0 {
			call(pDwmSetWindowAttribute, hwnd, dwmwaDarkModeOld, uintptr(unsafe.Pointer(&on)), 4)
		}
	}

	call(pShowWindow, hwnd, swShow)
	call(pUpdateWindow, hwnd)

	var m winMsg
	for int32(call(pGetMessageW, uintptr(unsafe.Pointer(&m)), 0, 0, 0)) > 0 {
		call(pTranslateMessage, uintptr(unsafe.Pointer(&m)))
		call(pDispatchMessageW, uintptr(unsafe.Pointer(&m)))
	}
	return int(m.WParam)
}

func systemDPI() uint32 {
	if available(pGetDpiForSystem) {
		if d := uint32(call(pGetDpiForSystem)); d != 0 {
			return d
		}
	}
	screen := call(pGetDC, 0)
	defer call(pReleaseDC, 0, screen)
	if d := uint32(call(pGetDeviceCaps, screen, logPixelsX)); d != 0 {
		return d
	}
	return 96
}

// windowSize returns the outer window size whose client area is winW×winH
// logical pixels at the given DPI.
func windowSize(dpi uint32) (w, h int32) {
	s := float64(dpi) / 96
	rc := winRect{0, 0, int32(math.Round(winW * s)), int32(math.Round(winH * s))}
	if available(pAdjustWindowRectExForDpi) {
		call(pAdjustWindowRectExForDpi, uintptr(unsafe.Pointer(&rc)), windowStyle, 0, 0, uintptr(dpi))
	} else {
		call(pAdjustWindowRectEx, uintptr(unsafe.Pointer(&rc)), windowStyle, 0, 0)
	}
	return rc.Right - rc.Left, rc.Bottom - rc.Top
}

func wndProc(hwnd, msg, wparam, lparam uintptr) (result uintptr) {
	a := theApp
	if a == nil || a.hwnd != hwnd {
		return call(pDefWindowProcW, hwnd, msg, wparam, lparam)
	}
	defer func() {
		if r := recover(); r != nil {
			log.Printf("panic in window procedure (message %#x): %v", msg, r)
			result = call(pDefWindowProcW, hwnd, msg, wparam, lparam)
		}
	}()

	mouse := func() (float64, float64) {
		return float64(int16(lparam)) / a.scale, float64(int16(lparam>>16)) / a.scale
	}
	switch uint32(msg) {
	case wmPaint:
		a.onPaint()
		return 0
	case wmEraseBkgnd:
		return 1 // the back buffer covers everything; erasing would only flicker
	case wmMouseMove:
		if !a.tracking {
			tme := trackMouseEvent{Flags: tmeLeave, Hwnd: hwnd}
			tme.Size = uint32(unsafe.Sizeof(tme))
			call(pTrackMouseEvent, uintptr(unsafe.Pointer(&tme)))
			a.tracking = true
		}
		a.setHover(a.hitTest(mouse()))
		return 0
	case wmMouseLeave:
		a.tracking = false
		a.setHover(wNone)
		return 0
	case wmLButtonDn:
		a.pressed = a.hitTest(mouse())
		if a.pressed != wNone {
			call(pSetCapture, hwnd)
			a.invalidate()
		}
		return 0
	case wmLButtonUp:
		pressed := a.pressed
		a.pressed = wNone
		call(pReleaseCapture)
		a.invalidate()
		if pressed != wNone && pressed == a.hitTest(mouse()) {
			a.click(pressed)
		}
		return 0
	case wmSetCursor:
		if lparam&0xFFFF == htClient {
			cursor := a.cursorArrow
			if a.hover != wNone {
				cursor = a.cursorHand
			}
			call(pSetCursor, cursor)
			return 1
		}
	case wmKeyDown:
		switch wparam {
		case vkReturn:
			if !a.busy {
				a.click(wPrimary)
			}
		case vkSpace:
			if !a.busy && a.page == pageSetup {
				a.click(wCheck)
			}
		case vkEscape:
			if !a.busy {
				call(pDestroyWindow, hwnd)
			}
		}
		return 0
	case wmTimer:
		if wparam == workTimer {
			a.onTimer()
		}
		return 0
	case wmDpiChanged:
		a.scale = float64(wparam&0xFFFF) / 96
		a.freeFonts()
		rc := (*winRect)(ptrFromLParam(lparam)) // the size and position Windows suggests
		call(pSetWindowPos, hwnd, 0, uintptr(rc.Left), uintptr(rc.Top),
			uintptr(rc.Right-rc.Left), uintptr(rc.Bottom-rc.Top), swpNoZOrder|swpNoActivate)
		a.invalidate()
		return 0
	case wmClose:
		if !a.busy { // never abandon a half-written install
			call(pDestroyWindow, hwnd)
		}
		return 0
	case wmDestroy:
		a.freeFonts()
		a.freeBuffer()
		call(pPostQuitMessage, 0)
		return 0
	}
	return call(pDefWindowProcW, hwnd, msg, wparam, lparam)
}

// ---- state ---------------------------------------------------------------

func (a *app) reloadState() {
	a.installed = core.ReadState(a.mcDir)
	switch {
	case a.installed == nil:
		a.setStatus("Ready to install. It takes a few seconds and works offline.", toneMuted)
	case a.installed.ModVersion == a.payload.ModVersion:
		a.setStatus(fmt.Sprintf("Donut Client %s is already installed here.", a.installed.ModVersion), toneMuted)
	default:
		a.setStatus(fmt.Sprintf("Donut Client %s is installed here. Updating replaces it with %s.",
			a.installed.ModVersion, a.payload.ModVersion), toneMuted)
	}
}

func (a *app) setStatus(s string, t tone) { a.status, a.statusTone = s, t }

func (a *app) primaryLabel() string {
	switch {
	case a.page == pageDone:
		return "Finish"
	case a.installed == nil:
		return "Install"
	case a.installed.ModVersion == a.payload.ModVersion:
		return "Reinstall"
	default:
		return "Update"
	}
}

// secondaryLabel is empty when the secondary button isn't shown.
func (a *app) secondaryLabel() string {
	switch {
	case a.page == pageDone:
		return "Open folder"
	case a.installed != nil:
		return "Uninstall"
	}
	return ""
}

func (a *app) hitTest(x, y float64) widget {
	if a.busy {
		return wNone
	}
	switch {
	case rPrimary.contains(x, y):
		return wPrimary
	case a.secondaryLabel() != "" && rSecondary.contains(x, y):
		return wSecondary
	case a.page == pageSetup && rBrowse.contains(x, y):
		return wBrowse
	case a.page == pageSetup && rCheckRow.contains(x, y):
		return wCheck
	}
	return wNone
}

func (a *app) setHover(w widget) {
	if a.hover != w {
		a.hover = w
		a.invalidate()
	}
}

func (a *app) invalidate() {
	if a.hwnd != 0 {
		call(pInvalidateRect, a.hwnd, 0, 0)
	}
}

func (a *app) click(w widget) {
	switch {
	case w == wPrimary && a.page == pageDone:
		call(pDestroyWindow, a.hwnd)
	case w == wPrimary:
		a.startInstall()
	case w == wSecondary && a.page == pageDone:
		openInExplorer(a.hwnd, a.result.GameDir)
	case w == wSecondary && a.installed != nil:
		a.startUninstall()
	case w == wBrowse:
		if dir, ok := browseForFolder(a.hwnd, "Choose your Minecraft folder (the one that contains launcher_profiles.json)", a.mcDir); ok {
			a.mcDir = dir
			a.reloadState()
			if a.installed != nil {
				a.separate = a.installed.Separate
			}
		}
	case w == wCheck:
		a.separate = !a.separate
	}
	a.invalidate()
}

// confirmLauncherClosed nags until the Minecraft Launcher is closed, or the
// user decides to carry on regardless. It returns false on Cancel.
func (a *app) confirmLauncherClosed() bool {
	for launcherRunning() {
		switch messageBox(a.hwnd, "The Minecraft Launcher is open.\n\n"+
			"Close it first, then choose Try Again. Otherwise the launcher can overwrite the change when it exits.",
			mbCancelTryContinue|mbIconWarning) {
		case idCancel:
			return false
		case idContinue:
			return true
		}
	}
	return true
}

func (a *app) startInstall() {
	if err := core.Check(a.mcDir); err != nil {
		messageBox(a.hwnd, explain(err)+"\n\nFolder: "+a.mcDir+
			"\n\nIf Minecraft keeps its data somewhere else, click Browse and pick that folder.", mbOK|mbIconWarning)
		return
	}
	if !a.confirmLauncherClosed() {
		return
	}
	a.startWork(false)
}

func (a *app) startUninstall() {
	if messageBox(a.hwnd, "Remove Donut Client?\n\n"+
		"The mod and its launcher profile will be removed. Your worlds, screenshots and settings are kept.",
		mbOKCancel|mbIconQuestion) != idOK {
		return
	}
	if !a.confirmLauncherClosed() {
		return
	}
	a.startWork(true)
}

func (a *app) startWork(uninstall bool) {
	w := &work{}
	a.work, a.busy, a.uninstall, a.shown = w, true, uninstall, 0
	a.hover, a.pressed = wNone, wNone
	if uninstall {
		a.setStatus("Removing Donut Client…", toneMuted)
	} else {
		a.setStatus("Installing Donut Client…", toneMuted)
	}
	dir, separate, payload := a.mcDir, a.separate, a.payload
	go func() {
		var (
			ires *core.Result
			ures *core.UninstallResult
			err  error
		)
		defer func() {
			if r := recover(); r != nil {
				err = fmt.Errorf("unexpected error: %v", r)
			}
			w.mu.Lock()
			w.install, w.uninstall, w.err, w.done, w.target = ires, ures, err, true, 1
			w.mu.Unlock()
		}()
		if uninstall {
			ures, err = core.Uninstall(dir)
			return
		}
		ires, err = core.Install(payload, core.Options{MinecraftDir: dir, Separate: separate,
			Progress: func(f float64, step string) {
				w.mu.Lock()
				w.target, w.step = f, step
				w.mu.Unlock()
			}})
	}()
	call(pSetTimer, a.hwnd, workTimer, 15, 0)
	a.invalidate()
}

// onTimer advances the progress bar while a job runs. The work itself takes
// milliseconds; the bar eases after it so the result doesn't just blink in.
func (a *app) onTimer() {
	w := a.work
	if w == nil {
		call(pKillTimer, a.hwnd, workTimer)
		return
	}
	w.mu.Lock()
	target, step, done, err := w.target, w.step, w.done, w.err
	w.mu.Unlock()

	if step != "" && !done {
		a.setStatus(step+"…", toneMuted)
	}
	a.shown = math.Min(target, a.shown+(target-a.shown)*0.12+0.006)
	if done && (err != nil || a.shown >= 0.999) {
		call(pKillTimer, a.hwnd, workTimer)
		a.finishWork(w)
	}
	a.invalidate()
}

func (a *app) finishWork(w *work) {
	a.busy, a.work = false, nil
	a.installed = core.ReadState(a.mcDir)
	switch {
	case w.err != nil:
		log.Printf("job failed (uninstall=%v, dir=%s): %v", a.uninstall, a.mcDir, w.err)
		if a.uninstall {
			a.setStatus("Donut Client couldn't be removed.", toneError)
		} else {
			a.setStatus("The installation didn't finish.", toneError)
		}
		a.invalidate()
		call(pUpdateWindow, a.hwnd)
		messageBox(a.hwnd, explain(w.err), mbOK|mbIconError)
	case a.uninstall:
		log.Printf("uninstalled from %s", a.mcDir)
		msg := "Donut Client was removed."
		if w.uninstall != nil && w.uninstall.KeptGameDir != "" {
			msg += " Your worlds and settings were kept."
		}
		a.setStatus(msg, toneGood)
	default:
		log.Printf("installed %s to %s (version %s)", a.payload.ModVersion, w.install.GameDir, w.install.VersionID)
		a.result, a.page = w.install, pageDone
		if len(w.install.Warnings) > 0 {
			a.setStatus(w.install.Warnings[0], toneWarn)
		} else {
			a.setStatus("Installed. Have fun!", toneGood)
		}
	}
}

// ---- drawing -------------------------------------------------------------

func (a *app) onPaint() {
	var ps paintStruct
	hdc := call(pBeginPaint, a.hwnd, uintptr(unsafe.Pointer(&ps)))
	defer call(pEndPaint, a.hwnd, uintptr(unsafe.Pointer(&ps)))

	var rc winRect
	call(pGetClientRect, a.hwnd, uintptr(unsafe.Pointer(&rc)))
	w, h := int(rc.Right), int(rc.Bottom)
	if w <= 0 || h <= 0 || !a.ensureBuffer(w, h) {
		return
	}

	call(pGdiFlush) // GDI must be done with the buffer before we write pixels
	a.texts = a.texts[:0]
	a.draw()
	for _, t := range a.texts {
		call(pSelectObject, a.memDC, t.font)
		call(pSetTextColor, a.memDC, uintptr(t.color.R)|uintptr(t.color.G)<<8|uintptr(t.color.B)<<16)
		str := uintptr(unsafe.Pointer(utf16(t.s)))
		rc := t.rc
		if t.format&dtWordBreak != 0 { // DrawText can't centre wrapped text itself
			m := rc
			call(pDrawTextW, a.memDC, str, ^uintptr(0), uintptr(unsafe.Pointer(&m)), uintptr(t.format|dtCalcRect))
			if extra := (rc.Bottom - rc.Top) - (m.Bottom - m.Top); extra > 0 {
				rc.Top += extra / 2
			}
		}
		call(pDrawTextW, a.memDC, str, ^uintptr(0), uintptr(unsafe.Pointer(&rc)), uintptr(t.format))
	}
	call(pBitBlt, hdc, 0, 0, uintptr(w), uintptr(h), a.memDC, 0, 0, srcCopy)
}

func (a *app) ensureBuffer(w, h int) bool {
	if a.memDC != 0 && w == a.bufW && h == a.bufH {
		return true
	}
	a.freeBuffer()
	screen := call(pGetDC, 0)
	a.memDC = call(pCreateCompatibleDC, screen)
	call(pReleaseDC, 0, screen)
	if a.memDC == 0 {
		return false
	}
	bi := bitmapInfoHeader{Width: int32(w), Height: -int32(h), Planes: 1, BitCount: 32} // negative height: top-down
	bi.Size = uint32(unsafe.Sizeof(bi))
	var bits unsafe.Pointer
	a.dib = call(pCreateDIBSection, a.memDC, uintptr(unsafe.Pointer(&bi)), 0, uintptr(unsafe.Pointer(&bits)), 0, 0)
	if a.dib == 0 || bits == nil {
		a.freeBuffer()
		return false
	}
	a.oldBmp = call(pSelectObject, a.memDC, a.dib)
	call(pSetBkMode, a.memDC, bkTransparent)
	a.canvas = gfx.Wrap(unsafe.Slice((*byte)(bits), w*h*4), w, h, w*4)
	a.bufW, a.bufH = w, h
	return true
}

func (a *app) freeBuffer() {
	if a.memDC != 0 {
		if a.oldBmp != 0 {
			call(pSelectObject, a.memDC, a.oldBmp)
		}
		call(pDeleteDC, a.memDC)
	}
	if a.dib != 0 {
		call(pDeleteObject, a.dib)
	}
	a.memDC, a.dib, a.oldBmp, a.canvas, a.bufW, a.bufH = 0, 0, 0, nil, 0, 0
}

func (a *app) font(size float64, weight int) uintptr {
	key := fontKey{int(size * 10), weight}
	if f := a.fonts[key]; f != 0 {
		return f
	}
	height := -int32(math.Round(size * a.scale)) // negative: character height in pixels
	f := call(pCreateFontW, uintptr(height), 0, 0, 0, uintptr(weight), 0, 0, 0,
		defaultCharset, 0, 0, cleartypeQual, 0, uintptr(unsafe.Pointer(utf16("Segoe UI"))))
	a.fonts[key] = f
	return f
}

func (a *app) freeFonts() {
	if a.memDC != 0 {
		// Make sure no font we're about to delete is still selected.
		call(pSelectObject, a.memDC, call(pGetStockObject, defaultGUIFont))
	}
	for k, f := range a.fonts {
		call(pDeleteObject, f)
		delete(a.fonts, k)
	}
}

// px converts logical pixels to device pixels.
func (a *app) px(v float64) float64 { return v * a.scale }

// label queues text to be drawn in the logical rectangle r once the shapes
// are done.
func (a *app) label(s string, size float64, weight int, col gfx.Color, r rect, format uint32) {
	a.texts = append(a.texts, textOp{
		s: s, font: a.font(size, weight), color: col, format: format | dtNoPrefix,
		rc: winRect{
			int32(math.Round(a.px(r.x))), int32(math.Round(a.px(r.y))),
			int32(math.Round(a.px(r.x + r.w))), int32(math.Round(a.px(r.y + r.h))),
		},
	})
}

func (a *app) roundRect(r rect, radius float64, p gfx.Paint) {
	a.canvas.RoundRect(a.px(r.x), a.px(r.y), a.px(r.w), a.px(r.h), a.px(radius), p)
}

func (a *app) outline(r rect, radius float64, col gfx.Color) {
	a.canvas.RoundRectStroke(a.px(r.x), a.px(r.y), a.px(r.w), a.px(r.h), a.px(radius), math.Max(1, math.Round(a.scale)), gfx.Solid(col))
}

func (a *app) line(x1, y1, x2, y2, width float64, col gfx.Color) {
	a.canvas.Line(a.px(x1), a.px(y1), a.px(x2), a.px(y2), a.px(width), gfx.Solid(col))
}

func (a *app) draw() {
	c := a.canvas
	c.Clear(colBG)
	c.Glow(a.px(78), a.px(70), a.px(230), gfx.Pink.Alpha(0.17))
	c.Glow(a.px(winW-10), a.px(-40), a.px(320), colPurple.Alpha(0.13))

	gfx.DrawDonut(c, a.px(78), a.px(74), a.px(94))
	a.label("Donut Client", 31, fwSemibold, colText, rect{142, 28, 460, 48}, dtSingleLine|dtVCenter)
	a.label(fmt.Sprintf("Version %s   ·   Minecraft %s   ·   Fabric", a.payload.ModVersion, a.payload.MinecraftVersion),
		13.5, fwNormal, colMuted, rect{144, 78, 460, 24}, dtSingleLine|dtVCenter)

	if a.page == pageDone {
		a.drawDone()
	} else {
		a.drawSetup()
	}
	a.drawFooter()
}

var features = []struct {
	title, desc string
	color       gfx.Color
}{
	{"FPS counter", "Live frame rate in the corner", gfx.Pink},
	{"Coordinates", "XYZ position and facing", colCyan},
	{"Keystrokes", "WASD and mouse overlay  ·  press K", colYellow},
	{"Zoom", "Hold C to zoom in", colMint},
}

func (a *app) drawSetup() {
	// What you get: a 2×2 grid of feature cards.
	const cw, ch, gap = 282.0, 54.0, 10.0
	for i, f := range features {
		r := rect{32 + float64(i%2)*(cw+12), 142 + float64(i/2)*(ch+gap), cw, ch}
		a.roundRect(r, 12, gfx.Solid(colCard))
		a.outline(r, 12, colBorder)
		badge := rect{r.x + 12, r.y + 12, 30, 30}
		a.roundRect(badge, 9, gfx.Solid(f.color.Alpha(0.16)))
		a.featureIcon(i, badge.x+15, badge.y+15, f.color)
		a.label(f.title, 14, fwSemibold, colText, rect{r.x + 54, r.y + 8, cw - 64, 20}, dtSingleLine|dtVCenter)
		a.label(f.desc, 12, fwNormal, colMuted, rect{r.x + 54, r.y + 28, cw - 64, 18}, dtSingleLine|dtVCenter|dtEndEllipsis)
	}

	// Where it goes.
	a.label("MINECRAFT FOLDER", 11, fwBold, colFaint, rect{33, 276, 300, 18}, dtSingleLine|dtVCenter)
	a.roundRect(rPath, 10, gfx.Solid(colField))
	a.outline(rPath, 10, colBorder)
	a.label(a.mcDir, 13, fwNormal, colText, rect{rPath.x + 14, rPath.y, rPath.w - 28, rPath.h}, dtSingleLine|dtVCenter|dtPathEllipsis)
	a.button(wBrowse, rBrowse, "Browse…", false)

	// Separate-folder choice.
	box := rect{rCheckRow.x, rCheckRow.y + 3, 20, 20}
	switch {
	case a.separate:
		a.roundRect(box, 6, gfx.VGradient(a.px(box.y), a.px(box.y+box.h), colPrimTop, colPrimBot))
		a.canvas.Polyline([][2]float64{
			{a.px(box.x + 5.2), a.px(box.y + 10.4)}, {a.px(box.x + 8.6), a.px(box.y + 13.8)}, {a.px(box.x + 14.8), a.px(box.y + 6.6)},
		}, a.px(2.1), gfx.Solid(gfx.RGB(0xFFFFFF)))
	default:
		a.roundRect(box, 6, gfx.Solid(colField))
		border := colBorder
		if a.hover == wCheck {
			border = colFaint
		}
		a.outline(box, 6, border)
	}
	textCol, hintCol := colText, colMuted
	if a.busy {
		textCol, hintCol = colMuted, colFaint
	}
	a.label("Keep Donut Client in its own folder (recommended)", 13.5, fwNormal, textCol,
		rect{rCheckRow.x + 32, rCheckRow.y, 540, 26}, dtSingleLine|dtVCenter)
	a.label("Separate mods and worlds, so nothing else is affected. Settings and servers are copied over.", 12, fwNormal, hintCol,
		rect{rCheckRow.x + 32, rCheckRow.y + 24, 540, 18}, dtSingleLine|dtVCenter|dtEndEllipsis)
}

// featureIcon draws one of the small line icons, centred at (cx, cy).
func (a *app) featureIcon(i int, cx, cy float64, col gfx.Color) {
	switch i {
	case 0: // rising bars
		a.line(cx-6, cy+6, cx-6, cy+2, 3, col)
		a.line(cx, cy+6, cx, cy-2, 3, col)
		a.line(cx+6, cy+6, cx+6, cy-6, 3, col)
	case 1: // crosshair
		for _, d := range [][2]float64{{1, 0}, {-1, 0}, {0, 1}, {0, -1}} {
			a.line(cx+d[0]*4, cy+d[1]*4, cx+d[0]*8.5, cy+d[1]*8.5, 2, col)
		}
		a.canvas.Circle(a.px(cx), a.px(cy), a.px(1.7), gfx.Solid(col))
	case 2: // key cap
		a.canvas.RoundRectStroke(a.px(cx-8.5), a.px(cy-7.5), a.px(17), a.px(15), a.px(4.5), a.px(2), gfx.Solid(col))
		a.line(cx-3, cy+0.5, cx+3, cy+0.5, 2, col)
	case 3: // magnifier
		a.canvas.RoundRectStroke(a.px(cx-8), a.px(cy-8), a.px(12.5), a.px(12.5), a.px(6.25), a.px(2), gfx.Solid(col))
		a.line(cx+3.2, cy+3.2, cx+7.5, cy+7.5, 2.4, col)
	}
}

func (a *app) drawDone() {
	a.roundRect(rPanel, 14, gfx.Solid(colCard))
	a.outline(rPanel, 14, colBorder)

	// Success badge.
	bx, by := rPanel.x+46, rPanel.y+46
	a.canvas.Circle(a.px(bx), a.px(by), a.px(22), gfx.Solid(colGreen.Alpha(0.16)))
	a.canvas.Polyline([][2]float64{
		{a.px(bx - 8.5), a.px(by + 0.5)}, {a.px(bx - 2.5), a.px(by + 6.5)}, {a.px(bx + 9), a.px(by - 6.5)},
	}, a.px(3), gfx.Solid(colGreen))
	a.label("You're all set!", 21, fwSemibold, colText, rect{rPanel.x + 84, rPanel.y + 22, 460, 30}, dtSingleLine|dtVCenter)
	a.label(fmt.Sprintf("Donut Client %s is installed. Here's how to play:", a.payload.ModVersion), 13.5, fwNormal, colMuted,
		rect{rPanel.x + 85, rPanel.y + 51, 460, 22}, dtSingleLine|dtVCenter)

	steps := []string{
		"Open the Minecraft Launcher",
		"Choose “Donut Client” in the list next to the Play button",
		fmt.Sprintf("Press Play — the first start downloads Minecraft %s", a.payload.MinecraftVersion),
	}
	for i, s := range steps {
		y := rPanel.y + 104 + float64(i)*46
		a.canvas.Circle(a.px(rPanel.x+46), a.px(y+14), a.px(14), gfx.Solid(gfx.Pink.Alpha(0.17)))
		a.label(fmt.Sprint(i+1), 13, fwBold, gfx.PinkLight, rect{rPanel.x + 32, y, 28, 28}, dtSingleLine|dtVCenter|dtCenter)
		a.label(s, 14.5, fwNormal, colText, rect{rPanel.x + 84, y, 470, 28}, dtSingleLine|dtVCenter|dtEndEllipsis)
	}
}

func (a *app) drawFooter() {
	c := a.canvas
	c.Rect(0, a.px(410), a.px(winW), math.Max(1, math.Round(a.scale)), gfx.Solid(colBorder.Alpha(0.7)))
	if a.busy {
		c.Rect(0, a.px(409), a.px(winW*a.shown), a.px(3), gfx.Solid(gfx.Pink))
	}

	statusRight := rPrimary.x
	if a.secondaryLabel() != "" {
		statusRight = rSecondary.x
	}
	col := map[tone]gfx.Color{toneMuted: colMuted, toneGood: colGreen, toneWarn: colAmber, toneError: colRed}[a.statusTone]
	a.label(a.status, 12.5, fwNormal, col, rect{32, 424, statusRight - 32 - 18, 50}, dtWordBreak|dtEndEllipsis)

	if s := a.secondaryLabel(); s != "" {
		a.button(wSecondary, rSecondary, s, false)
	}
	a.button(wPrimary, rPrimary, a.primaryLabel(), true)
}

func (a *app) button(w widget, r rect, text string, primary bool) {
	hot := a.hover == w && a.pressed == wNone
	down := a.pressed == w && a.hover == w
	y0, y1 := a.px(r.y), a.px(r.y+r.h)
	textCol := colText
	switch {
	case primary:
		top, bottom := colPrimTop, colPrimBot
		switch {
		case a.busy:
			top, bottom = gfx.Mix(top, colBG, 0.62), gfx.Mix(bottom, colBG, 0.62)
			textCol = colMuted
		case down:
			top, bottom = gfx.Mix(top, colBG, 0.18), gfx.Mix(bottom, colBG, 0.18)
		case hot:
			top, bottom = gfx.Mix(top, gfx.RGB(0xFFFFFF), 0.14), gfx.Mix(bottom, gfx.RGB(0xFFFFFF), 0.14)
		}
		if !a.busy {
			a.canvas.Glow(a.px(r.x+r.w/2), a.px(r.y+r.h/2+6), a.px(r.w*0.62), gfx.Pink.Alpha(0.20))
			textCol = gfx.RGB(0xFFFFFF)
		}
		a.roundRect(r, 12, gfx.VGradient(y0, y1, top, bottom))
		a.label(text, 14.5, fwSemibold, textCol, r, dtSingleLine|dtVCenter|dtCenter)
	default:
		fill := colBtn
		switch {
		case a.busy:
			fill, textCol = gfx.Mix(colBtn, colBG, 0.5), colFaint
		case down:
			fill = gfx.Mix(colBtn, colBG, 0.3)
		case hot:
			fill = colBtnHot
		}
		a.roundRect(r, 10, gfx.Solid(fill))
		a.outline(r, 10, colBorder)
		a.label(text, 13.5, fwSemibold, textCol, r, dtSingleLine|dtVCenter|dtCenter)
	}
}
