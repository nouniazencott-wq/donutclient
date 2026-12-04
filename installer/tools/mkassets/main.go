// Command mkassets renders the Donut Client logo into the files the build
// needs: the exe icon (.ico) and PNGs for the launcher profile and mod icon.
//
//	go run ./tools/mkassets -ico winres/icon.ico -png payload/profile-icon.png:128
package main

import (
	"bytes"
	"encoding/binary"
	"flag"
	"fmt"
	"image"
	"image/png"
	"os"
	"path/filepath"
	"strconv"
	"strings"

	"donutclient/installer/gfx"
)

type pngList []string

func (p *pngList) String() string     { return strings.Join(*p, ",") }
func (p *pngList) Set(v string) error { *p = append(*p, v); return nil }

func main() {
	ico := flag.String("ico", "", "write a multi-size Windows .ico to this path")
	var pngs pngList
	flag.Var(&pngs, "png", "write a PNG as path:size (repeatable)")
	flag.Parse()

	if *ico != "" {
		must(writeFile(*ico, encodeICO([]int{16, 20, 24, 32, 40, 48, 64, 256})))
	}
	for _, spec := range pngs {
		path, sizeStr, ok := strings.Cut(spec, ":")
		size, err := strconv.Atoi(sizeStr)
		if !ok || err != nil || size <= 0 {
			must(fmt.Errorf("bad -png value %q, want path:size", spec))
		}
		must(writeFile(path, encodePNG(gfx.DonutImage(size))))
	}
}

func encodePNG(img image.Image) []byte {
	var buf bytes.Buffer
	must(png.Encode(&buf, img))
	return buf.Bytes()
}

// encodeICO builds an icon file. Small sizes are stored as classic 32-bit
// bitmaps and 256px as PNG, which is what Windows itself ships.
func encodeICO(sizes []int) []byte {
	var images [][]byte
	for _, s := range sizes {
		img := gfx.DonutImage(s)
		if s >= 256 {
			images = append(images, encodePNG(img))
		} else {
			images = append(images, encodeIconBMP(img))
		}
	}

	var out bytes.Buffer
	le := binary.LittleEndian
	binary.Write(&out, le, [3]uint16{0, 1, uint16(len(sizes))})
	offset := 6 + 16*len(sizes)
	for i, s := range sizes {
		dim := uint8(s) // 256 wraps to 0, which is how the format spells 256
		out.Write([]byte{dim, dim, 0, 0})
		binary.Write(&out, le, [2]uint16{1, 32})
		binary.Write(&out, le, [2]uint32{uint32(len(images[i])), uint32(offset)})
		offset += len(images[i])
	}
	for _, data := range images {
		out.Write(data)
	}
	return out.Bytes()
}

// encodeIconBMP writes the headerless DIB used inside .ico files: a
// bottom-up BGRA colour bitmap followed by a 1-bit transparency mask.
func encodeIconBMP(img *image.NRGBA) []byte {
	w, h := img.Bounds().Dx(), img.Bounds().Dy()
	var out bytes.Buffer
	le := binary.LittleEndian
	binary.Write(&out, le, struct {
		Size          uint32
		Width, Height int32
		Planes, Bits  uint16
		Compression   uint32
		SizeImage     uint32
		XPPM, YPPM    int32
		Used, Imp     uint32
	}{Size: 40, Width: int32(w), Height: int32(h * 2), Planes: 1, Bits: 32})

	for y := h - 1; y >= 0; y-- {
		for x := 0; x < w; x++ {
			p := img.Pix[y*img.Stride+x*4:]
			out.Write([]byte{p[2], p[1], p[0], p[3]})
		}
	}
	rowBytes := (w + 31) / 32 * 4
	for y := h - 1; y >= 0; y-- {
		row := make([]byte, rowBytes)
		for x := 0; x < w; x++ {
			if img.Pix[y*img.Stride+x*4+3] == 0 {
				row[x/8] |= 0x80 >> (x % 8)
			}
		}
		out.Write(row)
	}
	return out.Bytes()
}

func writeFile(path string, data []byte) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	return os.WriteFile(path, data, 0o644)
}

func must(err error) {
	if err != nil {
		fmt.Fprintln(os.Stderr, "mkassets:", err)
		os.Exit(1)
	}
}
