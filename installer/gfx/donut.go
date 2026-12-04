package gfx

import (
	"image"
	"math"
)

// Brand colours shared by the logo and the installer window.
var (
	Pink      = RGB(0xFF5FA2)
	PinkLight = RGB(0xFF8CC0)
	PinkDeep  = RGB(0xEE3F8B)
)

var sprinkleColors = []Color{
	RGB(0xFFFFFF), RGB(0xFFE066), RGB(0x6FE3FF), RGB(0x8CF5A7), RGB(0xB79BFF),
}

// DrawDonut paints the Donut Client logo — a pink-frosted donut with
// sprinkles — centred at (cx, cy) inside a size×size box.
func DrawDonut(c *Canvas, cx, cy, size float64) {
	u := size
	ring := func(outer, inner func(a float64) float64) func(x, y float64) float64 {
		return func(x, y float64) float64 {
			d := math.Hypot(x-cx, y-cy)
			a := math.Atan2(y-cy, x-cx)
			return math.Max(d-outer(a), inner(a)-d)
		}
	}
	constant := func(r float64) func(float64) float64 { return func(float64) float64 { return r } }
	box := func(r float64) (float64, float64, float64, float64) { return cx - r, cy - r, cx + r, cy + r }

	// Soft drop shadow so the donut lifts off dark and light backgrounds alike.
	if u >= 40 {
		sx0, sy0, sx1, sy1 := box(0.5 * u)
		c.Shape(sx0, sy0, sx1, sy1+0.04*u, 0.07*u, func(x, y float64) float64 {
			return math.Hypot(x-cx, y-(cy+0.035*u)) - 0.44*u
		}, Solid(Color{0, 0, 0, 90}))
	}

	// Dough.
	x0, y0, x1, y1 := box(0.47 * u)
	c.Shape(x0, y0, x1, y1, 1, ring(constant(0.46*u), constant(0.14*u)),
		VGradient(cy-0.46*u, cy+0.46*u, RGB(0xF3C482), RGB(0xC27F3A)))

	// Frosting with a wavy, dripping edge.
	frostOuter := func(a float64) float64 { return 0.385*u + 0.024*u*math.Sin(7*a+0.6) }
	frostInner := func(a float64) float64 { return 0.205*u + 0.012*u*math.Sin(5*a+2.0) }
	c.Shape(x0, y0, x1, y1, 1, ring(frostOuter, frostInner),
		VGradient(cy-0.4*u, cy+0.4*u, PinkLight, PinkDeep))

	// Glossy highlight on the upper-left of the frosting.
	if u >= 24 {
		var arc [][2]float64
		for deg := 198.0; deg <= 262; deg += 4 {
			a := deg * math.Pi / 180
			arc = append(arc, [2]float64{cx + 0.325*u*math.Cos(a), cy + 0.325*u*math.Sin(a)})
		}
		c.Polyline(arc, 0.036*u, Solid(Color{255, 255, 255, 110}))
	}

	// Sprinkles: fixed positions so every render is identical.
	if u >= 28 {
		n := 13
		seed := uint32(0x9E3779B9)
		rnd := func() float64 {
			seed = seed*1664525 + 1013904223
			return float64(seed>>8) / float64(1<<24)
		}
		for i := 0; i < n; i++ {
			a := (float64(i)+0.15+0.5*rnd())/float64(n)*2*math.Pi + 0.3
			// Keep clear of the highlight arc.
			if deg := math.Mod(a*180/math.Pi, 360); deg > 190 && deg < 270 && i%2 == 0 {
				rnd()
				rnd()
				continue
			}
			r := (0.255 + 0.085*rnd()) * u
			rot := rnd() * math.Pi
			px, py := cx+r*math.Cos(a), cy+r*math.Sin(a)
			hl := 0.03 * u
			dx, dy := hl*math.Cos(rot), hl*math.Sin(rot)
			c.Line(px-dx, py-dy, px+dx, py+dy, 0.03*u, Solid(sprinkleColors[i%len(sprinkleColors)]))
		}
	}
}

// DonutImage renders the logo on a transparent square of the given size.
func DonutImage(size int) *image.NRGBA {
	c := New(size, size)
	DrawDonut(c, float64(size)/2, float64(size)/2, float64(size))
	return c.Image()
}
