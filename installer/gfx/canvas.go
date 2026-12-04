// Package gfx is a tiny dependency-free software rasterizer.
//
// The installer draws its whole window with it (rounded cards, buttons, the
// donut logo) and the asset generator uses the same code to produce the exe
// icon, so the logo looks identical everywhere. Shapes are described by
// signed distance functions, which gives anti-aliased edges for free.
package gfx

import (
	"image"
	"math"
)

// Color is a straight-alpha RGBA colour.
type Color struct{ R, G, B, A uint8 }

// RGB builds an opaque colour from 0xRRGGBB.
func RGB(hex uint32) Color {
	return Color{uint8(hex >> 16), uint8(hex >> 8), uint8(hex), 255}
}

// Alpha returns c with its opacity scaled by a (0..1).
func (c Color) Alpha(a float64) Color {
	c.A = uint8(clamp(float64(c.A)*a, 0, 255) + 0.5)
	return c
}

// Mix linearly interpolates between a and b (t=0 → a, t=1 → b).
func Mix(a, b Color, t float64) Color {
	t = clamp(t, 0, 1)
	l := func(x, y uint8) uint8 { return uint8(float64(x) + (float64(y)-float64(x))*t + 0.5) }
	return Color{l(a.R, b.R), l(a.G, b.G), l(a.B, b.B), l(a.A, b.A)}
}

// Paint returns the colour for the pixel centred at (x, y).
type Paint func(x, y float64) Color

// Solid paints a single colour.
func Solid(c Color) Paint { return func(_, _ float64) Color { return c } }

// VGradient paints a vertical gradient from top (at y0) to bottom (at y1).
func VGradient(y0, y1 float64, top, bottom Color) Paint {
	return func(_, y float64) Color { return Mix(top, bottom, (y-y0)/(y1-y0)) }
}

// Canvas is a top-down BGRA pixel buffer with straight alpha. The byte order
// matches a 32-bit Windows DIB section so the window can be painted in place.
type Canvas struct {
	W, H   int
	Stride int
	Pix    []byte
}

// New allocates a transparent canvas.
func New(w, h int) *Canvas {
	return &Canvas{W: w, H: h, Stride: w * 4, Pix: make([]byte, w*h*4)}
}

// Wrap draws into an existing BGRA buffer (e.g. DIB section memory).
func Wrap(pix []byte, w, h, stride int) *Canvas {
	return &Canvas{W: w, H: h, Stride: stride, Pix: pix}
}

// Clear fills the whole canvas with c, replacing what was there.
func (c *Canvas) Clear(col Color) {
	for y := 0; y < c.H; y++ {
		row := c.Pix[y*c.Stride : y*c.Stride+c.W*4]
		for x := 0; x < len(row); x += 4 {
			row[x], row[x+1], row[x+2], row[x+3] = col.B, col.G, col.R, col.A
		}
	}
}

// blend composites col over the pixel at (x, y) with the given coverage.
func (c *Canvas) blend(x, y int, col Color, cov float64) {
	sa := float64(col.A) / 255 * cov
	if sa <= 0 {
		return
	}
	p := c.Pix[y*c.Stride+x*4 : y*c.Stride+x*4+4 : y*c.Stride+x*4+4]
	da := float64(p[3]) / 255
	oa := sa + da*(1-sa)
	if oa <= 0 {
		return
	}
	mix := func(s, d uint8) uint8 {
		v := (float64(s)*sa + float64(d)*da*(1-sa)) / oa
		return uint8(v + 0.5)
	}
	p[0], p[1], p[2] = mix(col.B, p[0]), mix(col.G, p[1]), mix(col.R, p[2])
	p[3] = uint8(oa*255 + 0.5)
}

// Shape fills every pixel inside the bounding box where sdf is negative.
// sdf returns the signed distance to the shape's edge in pixels (negative
// inside). soft widens the anti-aliased edge: 1 is crisp, larger values give
// a blurry edge (used for shadows and glows).
func (c *Canvas) Shape(x0, y0, x1, y1 float64, soft float64, sdf func(x, y float64) float64, p Paint) {
	if soft < 1 {
		soft = 1
	}
	ix0 := max(int(math.Floor(x0-soft)), 0)
	iy0 := max(int(math.Floor(y0-soft)), 0)
	ix1 := min(int(math.Ceil(x1+soft)), c.W)
	iy1 := min(int(math.Ceil(y1+soft)), c.H)
	for y := iy0; y < iy1; y++ {
		fy := float64(y) + 0.5
		for x := ix0; x < ix1; x++ {
			fx := float64(x) + 0.5
			cov := 0.5 - sdf(fx, fy)/soft
			if cov <= 0 {
				continue
			}
			if cov > 1 {
				cov = 1
			}
			c.blend(x, y, p(fx, fy), cov)
		}
	}
}

func sdRoundRect(px, py, x, y, w, h, r float64) float64 {
	r = math.Min(r, math.Min(w, h)/2)
	qx := math.Abs(px-(x+w/2)) - (w/2 - r)
	qy := math.Abs(py-(y+h/2)) - (h/2 - r)
	return math.Hypot(math.Max(qx, 0), math.Max(qy, 0)) + math.Min(math.Max(qx, qy), 0) - r
}

func sdSegment(px, py, x1, y1, x2, y2 float64) float64 {
	dx, dy := x2-x1, y2-y1
	t := 0.0
	if l := dx*dx + dy*dy; l > 0 {
		t = clamp(((px-x1)*dx+(py-y1)*dy)/l, 0, 1)
	}
	return math.Hypot(px-(x1+t*dx), py-(y1+t*dy))
}

// RoundRect fills a rectangle with corner radius r.
func (c *Canvas) RoundRect(x, y, w, h, r float64, p Paint) {
	c.Shape(x, y, x+w, y+h, 1, func(px, py float64) float64 {
		return sdRoundRect(px, py, x, y, w, h, r)
	}, p)
}

// RoundRectStroke draws an lw-wide outline just inside the rectangle's edge.
func (c *Canvas) RoundRectStroke(x, y, w, h, r, lw float64, p Paint) {
	c.Shape(x, y, x+w, y+h, 1, func(px, py float64) float64 {
		d := sdRoundRect(px, py, x, y, w, h, r)
		return math.Max(d, -d-lw)
	}, p)
}

// Rect fills an axis-aligned rectangle.
func (c *Canvas) Rect(x, y, w, h float64, p Paint) { c.RoundRect(x, y, w, h, 0, p) }

// Circle fills a disc.
func (c *Canvas) Circle(cx, cy, r float64, p Paint) {
	c.Shape(cx-r, cy-r, cx+r, cy+r, 1, func(px, py float64) float64 {
		return math.Hypot(px-cx, py-cy) - r
	}, p)
}

// Polyline strokes connected segments with round caps and joins. Because the
// whole line is one shape, translucent strokes don't darken where segments
// overlap.
func (c *Canvas) Polyline(pts [][2]float64, width float64, p Paint) {
	if len(pts) < 2 {
		return
	}
	x0, y0, x1, y1 := pts[0][0], pts[0][1], pts[0][0], pts[0][1]
	for _, q := range pts {
		x0, y0 = math.Min(x0, q[0]), math.Min(y0, q[1])
		x1, y1 = math.Max(x1, q[0]), math.Max(y1, q[1])
	}
	hw := width / 2
	c.Shape(x0-hw, y0-hw, x1+hw, y1+hw, 1, func(px, py float64) float64 {
		d := math.Inf(1)
		for i := 0; i+1 < len(pts); i++ {
			d = math.Min(d, sdSegment(px, py, pts[i][0], pts[i][1], pts[i+1][0], pts[i+1][1]))
		}
		return d - hw
	}, p)
}

// Line strokes a single segment with round caps.
func (c *Canvas) Line(x1, y1, x2, y2, width float64, p Paint) {
	c.Polyline([][2]float64{{x1, y1}, {x2, y2}}, width, p)
}

// Glow paints a soft radial light that fades to nothing at radius r.
func (c *Canvas) Glow(cx, cy, r float64, col Color) {
	c.Shape(cx-r, cy-r, cx+r, cy+r, 1, func(_, _ float64) float64 { return -1 }, func(x, y float64) Color {
		t := 1 - math.Hypot(x-cx, y-cy)/r
		if t <= 0 {
			return Color{}
		}
		return col.Alpha(t * t)
	})
}

// Image copies the canvas into a standard image (for PNG export).
func (c *Canvas) Image() *image.NRGBA {
	img := image.NewNRGBA(image.Rect(0, 0, c.W, c.H))
	for y := 0; y < c.H; y++ {
		src := c.Pix[y*c.Stride : y*c.Stride+c.W*4]
		dst := img.Pix[y*img.Stride : y*img.Stride+c.W*4]
		for x := 0; x < len(src); x += 4 {
			dst[x], dst[x+1], dst[x+2], dst[x+3] = src[x+2], src[x+1], src[x], src[x+3]
		}
	}
	return img
}

func clamp(v, lo, hi float64) float64 { return math.Max(lo, math.Min(hi, v)) }
