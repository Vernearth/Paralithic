# The expression language

Everything Paralithic 0.8.1 accepts still works and gives the same terrain. The rest is new. In a terrain, above 0 is
ground, `y` grows upwards, and distances are blocks. The examples have `x`, `y` and `z`.

## Variables and blocks

```rust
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

```rust
let h = y < 40 ? 10 : 20;
let k = if h > 15 && x > 0 { h * 2 } else if z > 0 { 5 } else { 0 };
if(k > 10, k, h)
```

`= != < <= > >= && || !`. False is 0, true is 1, and any other number is true. Only the side that is needed is calculated.

## Loops

```rust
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

```rust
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

```rust
include "recipes"
max(karst(xyz, 66, 70, 60), hills(xyz, 60, 12, 150))
```

## Vectors

```rust
let p = vec3(x, y - 80, z);          // xyz is vec3(x, y, z), xz is vec2(x, z)
let q = rotateY(p, 30) * 0.5 + 1;    // arithmetic goes part by part
q.x + length(q.xz) + dot(p, q) + q.xzy.y
```

`length distance normalize dot cross angle(v)` and `rotate(v, degrees)` for a vec2. A vec2 has `.x` and `.z`. A vector can go where its numbers would: `noise(p.xz / 50)`, `fbm(p / 40, 4)`.

## Curves and lists

```rust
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

```rust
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

```rust
let p = repeat(xyz - vec3(0, 90, 0), 160);
let ring = arch(rotateY(p, 40), 30, 6 + noise(x / 9, y / 9, z / 9) * 2);
let ball = sphere(p - vec3(0, 34, 0), 11);
max(-sunion(ring, ball, 8), 64 - y)
```

A path is a curve through points on the ground, for a river, a road or a crest. The points are numbers.

- `path(x, z, [[0, 0], [100, 40], [180, 20]])`: the distance to it, in blocks.
- `pathAlong(x, z, points)`: how far along it the closest place is, from 0 to 1.
- `pathValue(x, z, [[0, 0, 70], [100, 40, 64]])`: each point has one more number, as the height of the water, and it goes from one to the other.

```math
let wind = noise(z / 40, x / 40) * 8;
let river = path(x + wind, z, [[0, 0], [100, 40], [180, 20]]);
64 - y - 6 * (1 - smoothstep(4, 14, river))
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

Patterns of the ground, from 0 to 1 and about 1 wide as well: `dunes(x, z, degrees)` with the wind to that side, `cracks(x, z, width)` is 1 in
the cracks of dry mud, `basalt(x, z)` is the height of columns, `craters(x, z, amount)` goes from -1 at the bottom to 0.3 on the rim.

## Numbers

`sin cos tan asin acos atan atan2 sinh cosh tanh rad deg exp ln log(10) sqrt pow abs sign floor ceil round min max` (as many
as you want), `cbrt hypot2 sigmoid`, `clamp saturate lerp mix remap remapc unlerp smoothstep smootherstep step fract mod sq cube hypot gauss logistic
easeIn easeOut easeInOut bias gain pulse triangle snap smin smax`, `pi`, `euler`.
For terrain: `terrace(h, size, sharpness)`, `ridge(n)`, `band(v, low, high, soft)`, `vein(n, width)`.

What a pack registers with one of these names is used instead of it.

### How steep it is

`gradient(e)` is a vec2 with how much `e` changes for each block of x and z, and `steepness(e)` its length. They follow the rules of the
derivative, so they cost much less than `grad` and `slope`, which calculate `e` in four places around. The numbers are a bit different:
`slope(h, 4)` sees 4 blocks away, `steepness(h)` only here. A sampler of the pack has no rule, and is measured half a block to each side.

### Tables

`bake(f, v, from, to, steps)`: `f(v)`, calculated beforehand at that many steps (256 without it) and straight in between. Outside of the
range it is the value at the end. For an expensive function of one number that does not depend on the place or the world:

```math
fn hill(v) = exp(-v * v) * 40 + pow(abs(v), 1.7);
bake(hill, noise(x / 90, z / 90) * 3, -3, 3) + 64 - y
```

## Values to try

```math
param height = 40 in 10..80;
noise(x / 120, z / 120) * height + 64 - y
```

It is a constant, unless the program gives the parser a `Params`: then `params.set("height", 55)` changes it everywhere without compiling again.
`Params.fixed(values)` has the values before compiling: they stay constants and cost nothing. What is needed beforehand, as the size of a `lowres` or the points of a path, can't be a param.

## Outputs

```rust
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

### In a profiler

The classes and methods have the names of the text. A part of a world file is `map_height_<hash>`, `ground_caves_<hash>` or `region_soft_<hash>`,
and other expressions have the name of `new Parser().name("terrain")`. In a large one, the methods are called as the `let` they
calculate (`gullies_3`) or the line they start at (`falls_line12_4`). Line numbers are of the text too, and 0 in an include. Expressions that
calculate the same share a class, with the name of the first.

### Modes

`new Parser().mode(Mode.FAST)` says how much an expression may change to be faster. The language is the same in all of them.

| Mode | What it gives up | What it does |
|---|---|---|
| `NORMAL` (default) | nothing | only what gives the same value |
| `FAST` | the last digits: about 1e-11 | joins constants (`x / 3 * 3` is `x`), `x^1.5` and `x^-2` without `pow`, a shorter `sin` and `cos` |
| `ULTRA` | about 6 digits | also approximates `sin cos tan exp ln log pow tanh atan atan2`, multiplies instead of dividing by a constant, takes out what is common in a sum |

In `FAST` and `ULTRA` numbers that are not finite, and a zero that divides, can give something else. In `ULTRA` also a `floor` right at the edge of a
cell. Changing the mode of a world that is already explored can move a few blocks where old and new chunks meet.

A part can have its own: `ultra { ... }`, `fast { ... }` and `normal { ... }` are blocks with a value. What has to be exact, as the edge of a cell, stays so:

```math
let cell = normal { floor(x / 49) };
ultra { sin(x / 30) * cos(z / 30) * 8 } + cell
```

### Looking for what is slow

`expression.report()` has the lines of the text with their part of the cost, the most expensive first, and what would be faster:
`line 2: 98% - The last octaves of this fbm are smaller than 2 blocks: 3 octaves show the same.` It is an estimate; `costs` measures.

`expression.warnings()` has what is allowed and probably a mistake: a name that is never used (write `_name` to keep it), a division by something
that is 0 somewhere, an if that always goes the same way.

### Leaving out what is empty

`expression.bounds(context, low, high)` is between what the result stays in a box. With `below()` all of it is air and with `above()` all of it is
ground, for sure, so a generator does not have to ask block by block. A function of the pack can be anything, unless it is a `BoundedFunction`.

### Starting faster

`Language.store(folder)` keeps the classes in a file of that folder. The next start reads them instead of making them again. The folder has to be only for this,
and only the program can write to it: what is there runs. Two programs can't share one.
