# The expression language

Everything Paralithic 0.8.1 accepts still works and gives the same terrain. The rest is new. In a terrain, above 0 is
ground, `y` grows upwards, and distances are blocks. The examples have `x`, `y` and `z`.

## Variables and blocks

```math
let base = 64;                       // never changes
var h = noise(x / 200, z / 200) * 30;  // can change
h += noise(x / 40, z / 40) * 5;      // = += -= *= /=
if h > 20 { h = 20 + (h - 20) / 3; } // changes what is outside of it
base + h - y                         // the last line is the result
```

A `;` or the end of the line ends a statement. `//`, `/* */` and `#` start comments. A `{ block }` is a value too: its names are
gone after it. What is written twice is calculated once, so give names to make it readable, not faster.

`let a := 1, b := 2 in a + b`, the old form, still works.

## Conditions

```math
let h = y < 40 ? 10 : 20;
let k = if h > 15 && x > 0 { h * 2 } else if z > 0 { 5 } else { 0 };
if(k > 10, k, h)
```

`= != < <= > >= && || !`. False is 0, true is 1, and any other number is true. Only the side that is needed is calculated.

## Loops

```math
var sum = 0;
var size = 1;
for i in 0..4 {
    sum += noise(x / 100 * size, z / 100 * size) / size;
    size *= 2;
}
for i in 0..10 step 2 { sum += i / 1000; }
var n = 1;
while n < 100 && n < abs(x) { n *= 2; }
sum + n
```

`0..4` is 0, 1, 2, 3. The most is 10 000 turns, 256 inside of another loop and 16 inside of two.

## Functions

```math
fn hill(cx, cz, radius) = 1 - saturate(length(xz - vec2(cx, cz)) / radius);
fn soft(v) {
    let t = saturate(v);
    t * t * (3 - 2 * t)
}
soft(hill(0, 0, 80)) * 40 + 64 - y
```

A function can take another (`fn twice(f, v) = f(f(v))`), and call itself when an `if` that does not need x, y or z ends it.
`include "math/mine.math"` reads functions and `let`s from a file of the pack. `include "recipes"` has whole landscapes:
hills, mesa, canyon, fjord, karst, archipelago, volcano, floatingIslands, overhangCliff, naturalArch.

```math
include "recipes"
max(karst(xyz, 66, 70, 60), hills(xyz, 60, 12, 150))
```

## Vectors

```math
let p = vec3(x, y - 80, z);          // xyz is vec3(x, y, z), xz is vec2(x, z)
let q = rotateY(p, 30) * 0.5 + 1;    // arithmetic goes part by part
q.x + length(q.xz) + dot(p, q) + q.xzy.y
```

`length distance normalize dot cross angle(v)` and `rotate(v, degrees)` for a vec2. A vec2 has `.x` and `.z`. A vector can go where its numbers would: `noise(p.xz / 50)`, `fbm(p / 40, 4)`.

## Curves and lists

```math
let continent = noise(x / 900, z / 900);
let height = spline(continent, [-1: 20, -0.1: 50, 0: 64, 0.2: 70, 0.6: 120, 1: 200]);
let line = curve(y, [0: 1, 100: 0]);       // straight between points
let level = steps(y, [0: 5, 60: 8]);       // the last point passed
height + line + level + [3, 5, 9][floor(random(x, z) * 3)] - y
```

`pick(i, list)` is `list[i]`, and `len(list)` how many there are. A spline never goes above or below the points around it. Outside, the first and the last value go on.

## The space

- `warp(e, dx, dz)`, `warp(e, dx, dy, dz)`: `e` seen from that much further. `at(e, x, z)`, `at(e, x, y, z)`: `e` at another place.
- `grad(e)`: how much `e` changes for a block in x, y and z. `slope(e)`: how steep it is on the map, 1 is 45°. `slope(e, 4)`
  looks 4 blocks away. They calculate `e` more times: use them on what is cheap, or inside of `lowres`.
- `lowres(e, 8)`: calculates `e` every 8 blocks of x and z (and of y with `lowres(e, 8, 4)`) and goes straight between them.

```math
let h = noise(x / 150, z / 150) * 40;
let steep = lowres(slope(h, 2), 8);
let wild = warp(noise(x / 60, y / 60, z / 60), noise(z / 90, x / 90) * 25, 0);
h + wild * 10 * smoothstep(0.2, 0.8, steep) + 64 - y
```

## Shapes

They give the distance to the surface: below 0 inside. A terrain is the opposite, so it is `-shape`, in blocks.
`sphere(p, r)`, `ellipsoid(p, radii)`, `box(p, sizes)`, `roundBox(p, sizes, r)`, `torus(p, ring, tube)`, `arch(p, ring, tube)`,
`cylinder(p, r, halfHeight)`, `capsule(p, a, b, r)`, `cone(p, r, height)`, `plane(p)`.

Together: `union`, `subtract(a, b)` (a without b), `intersect`; with `s` in front and a width at the end they melt:
`sunion(a, b, 6)`, `ssubtract`, `sintersect`. `solid(d, blocks)` turns a distance into a density from -1 to 1. `shell(d, thickness)` is hollow. Moving the place: `p - vec3(...)`, `rotateX` `rotateY` `rotateZ(p, degrees)`,
`twist(p, degreesPerBlock)`, `bend(p, degreesPerBlock)`, `repeat(p, size)`, `mirrorX(p)`, `mirrorZ(p)`, `around(p, n)`.

```math
let p = repeat(xyz - vec3(0, 90, 0), 160);
let ring = arch(rotateY(p, 40), 30, 6 + noise(x / 9, y / 9, z / 9) * 2);
let ball = sphere(p - vec3(0, 34, 0), 11);
max(-sunion(ring, ball, 8), 64 - y)
```

## Noise and chance

Without declaring a sampler, and different in each world. One hill or cell is about 1 wide: divide x and z by the size in blocks.

| | |
|---|---|
| `noise(x, z)` `noise(x, y, z)` | smooth, -1 to 1 |
| `fbm(x, z, octaves)` `fbm(x, y, z, octaves)` | with detail, -1 to 1 |
| `ridged(x, z, octaves)` `billow(x, z, octaves)` | crests, or cushions, 0 to 1 |
| `erosion(x, z, slopeX, slopeZ, octaves)` | gullies that run down a slope, given its `grad` |
| `cellDistance` `cellSecond` `cellEdge` `(x, z, jitter)` | to the point of the cell, to the next point, to the border |
| `cellValue` `cellX` `cellZ` `(x, z, jitter)` | a number from 0 to 1 for the cell, and where its point is |
| `cellDistance3(x, y, z, jitter)` | in three dimensions |
| `random(x)` `(x, z)` `(x, y, z)` | 0 to 1, for each block; `hash` is the same in every world |

## Numbers

`sin cos tan asin acos atan atan2 sinh cosh tanh rad deg exp ln log(10) sqrt pow abs sign floor ceil round min max` (as many
as you want), `cbrt hypot2 sigmoid`, `clamp saturate lerp mix remap remapc unlerp smoothstep smootherstep step fract mod sq cube hypot gauss logistic
easeIn easeOut easeInOut bias gain pulse triangle snap smin smax`, `pi`, `euler`.
For terrain: `terrace(h, size, sharpness)`, `ridge(n)`, `band(v, low, high, soft)`, `vein(n, width)`.

What a pack registers with one of these names is used instead of it.

## Outputs

```math
let h = noise(x / 120, z / 120) * 30 + 64;
out cave = 0.1 - abs(noise(x / 30, y / 20, z / 30));
h - y
```

An output is another result with the same variables. It costs nothing to who does not ask for it.

## Old habits that surprise

- `x-2^2` is `x + (-2)^2`: a `-` stuck to a number is of the number. Write `x - 2^2`. There is a warning.
- `-x^2` is `(-x)^2`, and `^` goes from left to right.
- `&&` and `||` go from left to right with the same strength: use parentheses.
- `2k` is 2000 and `5m` is 0.005 (n u m k M G).
- `log` is of base 10; `ln` is the natural one.

## Speed

Nothing to do for what is usual: numbers are worked out before, equal parts are calculated once, what does not depend on `y` is
calculated once for each column, what does not change in a loop is taken out of it. What is left to you: `lowres` for what
changes slowly, 2D noise instead of 3D where it is enough, and an `if` around what is only needed in some places.
