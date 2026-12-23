# Examples

Whole expressions to copy, from the smallest to a finished landscape, and the Java code to run them. The tests run every
example of this page. What each function does is in [language.md](language.md).

In a terrain, above 0 is ground, `y` grows upwards, and distances are blocks.

- [Before and after](#before-and-after)
- [Terrain, step by step](#terrain-step-by-step)
- [Caves, rivers and other outputs](#caves-rivers-and-other-outputs)
- [Shapes](#shapes)
- [Ready landscapes](#ready-landscapes)
- [Your own functions](#your-own-functions)
- [From Java](#from-java)
- [Errors](#errors)

## Before and after

The same hills, flat below 70 and softened above 100. In 0.8.1 everything had to be one formula:

```math
-y + if(64 + noise(x / 150, z / 150) * 50 < 70, 70, if(64 + noise(x / 150, z / 150) * 50 > 100, 100 + (64 + noise(x / 150, z / 150) * 50 - 100) / 3, 64 + noise(x / 150, z / 150) * 50))
```

Now:

```math
var h = 64 + noise(x / 150, z / 150) * 50;
if h < 70 { h = 70; }
if h > 100 { h = 100 + (h - 100) / 3; }
h - y
```

(`noise` is new too: before, the program had to register one.)

## Terrain, step by step

**Rolling hills.** Four octaves: big shapes with small ones on top.

```math
64 + fbm(x / 200, z / 200, 4) * 30 - y
```

**Plains, hills and mountains from one number.** The list says the height for each value of `continent`.

```math
let continent = fbm(x / 900, z / 900, 3);
let base = spline(continent, [-0.5: 30, -0.1: 58, 0: 65, 0.2: 80, 0.5: 140]);
base + fbm(x / 80, z / 80, 4) * 6 - y
```

**Mountains only where there is land for them.** The `if` leaves the expensive noise out everywhere else.

```math
let continent = fbm(x / 900, z / 900, 3);
let inland = smoothstep(0.05, 0.3, continent);
let crests = if inland <= 0 { 0 } else { ridged(x / 300, z / 300, 5) * 130 * inland };
66 + continent * 20 + crests - y
```

**Terraces.** Steps of 12 blocks. The last number says how sharp they are, from 0 to 1.

```math
let h = 70 + fbm(x / 220, z / 220, 4) * 60;
terrace(h, 12, 0.7) - y
```

**Dunes.** One gentle side and one steep side, bent so that they are not straight lines.

```math
let bend = noise(x / 120, z / 120) * 30;
let t = fract((x + bend) / 48);
let dune = t < 0.75 ? smoothstep(0, 0.75, t) : 1 - smoothstep(0.75, 1, t);
64 + dune * 11 * (0.6 + 0.4 * noise(x / 90, z / 90)) - y
```

**Overhangs only on steep ground.** `slope` says where. `lowres` calculates it every 8 blocks, because it costs more.

```math
let h = noise(x / 150, z / 150) * 40;
let steep = lowres(slope(h, 2), 8);
let rough = noise(x / 24, y / 18, z / 24) * 12 * smoothstep(0.2, 0.7, steep);
64 + h + rough - y
```

**Gullies that run down the slopes.** `erosion` needs to know which way is down: that is `grad`.

```math
let h = fbm(x / 260, z / 260, 3) * 80;
let g = grad(h);
70 + h + erosion(x / 30, z / 30, g.x, g.z, 3) * 9 * saturate(length(g.xz)) - y
```

**Craters**, one in each cell of 200 blocks.

```math
let far = cellDistance(x / 200, z / 200, 0.7) * 200;
let radius = 20 + cellValue(x / 200, z / 200, 0.7) * 30;
let t = far / radius;
let bowl = t < 1 ? (sq(t) - 1) * radius * 0.35 : 0;
let rim = gauss(t - 1.05, 0.15) * 5;
70 + bowl + rim + fbm(x / 60, z / 60, 3) * 3 - y
```

## Caves, rivers and other outputs

One text can give several results. They share the variables, and one that nobody asks for costs nothing.

```math
let h = 64 + fbm(x / 180, z / 180, 4) * 30;

// A river where a noise crosses 0
let middle = abs(noise(x / 400, z / 400)) * 400;
let valley = lerp(56, h, smoothstep(6, 60, middle));

// Tunnels where two noises are near 0 at once, closed near the surface
let tunnel = hypot(noise(x / 60, y / 40, z / 60), noise(x / 60 + 90, y / 40, z / 60));
out cave = (0.09 - tunnel) * saturate((valley - y - 6) / 10);
out river = middle < 6;

valley - y
```

## Shapes

Shapes give a distance: below 0 is inside, so a terrain is `-shape`. The `s` in front melts them together.

**A stone ring on the ground**, twelve stones around a center, every 300 blocks:

```math
let p = repeat(vec3(x, 0, z), 300) + vec3(0, y - 72, 0);
let stone = roundBox(around(p, 12) - vec3(22, 0, 0), vec3(2, 7, 3), 1);
max(-stone, 70 - y)
```

**A twisted tower with a hollow inside:**

```math
let p = twist(repeat(vec3(x, 0, z), 240) + vec3(0, y - 100, 0), 2);
let tower = roundBox(p, vec3(9, 34, 9), 2);
let room = box(p, vec3(6, 30, 6));
max(-subtract(tower, room), 68 - y)
```

**A mushroom rock.** Foot and hat melt over 6 blocks, and the noise makes it look worn.

```math
let p = repeat(vec3(x, 0, z), 90) + vec3(0, y - 70, 0);
let foot = cylinder(p - vec3(0, 6, 0), 4, 10);
let hat = ellipsoid(p - vec3(0, 18, 0), vec3(12, 5, 12));
let worn = noise(x / 7, y / 5, z / 7) * 1.5;
max(-sunion(foot, hat, 6) + worn, 70 - y)
```

## Ready landscapes

`include "recipes"` brings ten of them. Each one gives a density, so they work alone:

```math
include "recipes"
canyon(xyz, 110, 70, 30)    // height of the plain, depth, width
```

| Recipe | Numbers after `xyz` |
|---|---|
| `hills(xyz, 70, 20, 200)` | ground, height, size |
| `mesa(xyz, 70, 60, 220)` | ground, height, size |
| `canyon(xyz, 110, 70, 30)` | ground, depth, width |
| `fjord(xyz, 63, 110, 70)` | sea, height, width |
| `karst(xyz, 66, 70, 60)` | ground, height, size |
| `archipelago(xyz, 63, 50, 260)` | sea, height, size |
| `volcano(xyz, 68, 120, 130)` | ground, height, radius |
| `floatingIslands(xyz, 160, 150, 50)` | middle, size, thickness |
| `overhangCliff(xyz, 66, 60, 18)` | ground, height, reach |
| `naturalArch(xyz, 68, 26, 7)` | ground, radius, thickness |

[Pictures of all ten](https://github.com/Vernearth/Terra/blob/main/docs/showcase.md#ready-landscapes), made with our fork of Terra.

**Both at once:** the biggest of two densities. Islands over a fjord:

```math
include "recipes"
max(fjord(xyz, 63, 110, 70), floatingIslands(xyz, 210, 150, 40))
```

**From one to the other**, over a wide border:

```math
include "recipes"
let t = smoothstep(-0.15, 0.15, noise(x / 700, z / 700));
lerp(hills(xyz, 68, 14, 180), mesa(xyz, 68, 60, 220), t)
```

**With your own detail on top:**

```math
include "recipes"
volcano(xyz, 68, 120, 130) + noise(x / 9, y / 9, z / 9) * 1.5
```

## Your own functions

```math
fn soft(v) = v * v * (3 - 2 * v);

fn island(cx, cz, radius, height) {
    let d = length(xz - vec2(cx, cz)) + fbm(x / 40, z / 40, 3) * 12;
    soft(saturate(1 - d / radius)) * height
}

let land = max(island(0, 0, 160, 50), island(230, 90, 90, 25), island(-120, 210, 70, 18));
44 + land * 1.6 - y
```

A loop makes your own kind of noise:

```math
var sum = 0;
var size = 1;
var strength = 1;
for i in 0..5 {
    sum += (1 - abs(noise(x / 240 * size, z / 240 * size))) * strength;
    size *= 2.1;
    strength *= 0.45;
}
50 + sum * 32 - y
```

Functions that you use in many places go to a file of their own, and `include "math/mine.math"` brings them.

## From Java

**One value:**

```java
Parser parser = new Parser();
Scope scope = new Scope();
scope.addInvocationVariable("x");
scope.create("height", 40);                 // a constant
Expression hill = parser.parse("sin(x / 20) * height", scope);
double value = hill.evaluate(10);
```

**A terrain.** The noises change with the seed of the context. With `inner("y")`, what does not depend on `y` is kept for the whole column.

```java
record Seed(long key) implements KeyedContext {}

Parser parser = new Parser().inner("y");
Scope scope = new Scope();
for(String name : List.of("x", "y", "z")) scope.addInvocationVariable(name);

Expression terrain = parser.parse("include \"recipes\"\nmesa(xyz, 70, 60, 220)", scope);
Context seed = new Seed(1234);
for(int y = 319; y >= -64; y--) {           // y inside, x and z outside: that is what makes it fast
    boolean ground = terrain.evaluate(seed, x, y, z) > 0;
}
```

**Several results, and a look inside:**

```java
CompiledExpression compiled = parser.compile("""
    let h = 64 + fbm(x / 180, z / 180, 4) * 30;
    out cave = 0.1 - abs(noise(x / 40, y / 30, z / 40));
    h - y
    """, scope);

double density = compiled.evaluate(seed, 10, 70, 20);
double cave = compiled.output("cave").evaluate(seed, 10, 70, 20);
Map<String, Double> values = compiled.inspect(seed, 10, 70, 20);   // h, cave
boolean flat = !compiled.variable("h").dependsOn(1);               // h does not change with y, the argument 1
List<String> warnings = compiled.warnings();
```

**A function of yours**, called from the text:

```java
parser.registerFunction("river", new DynamicFunction() {
    @Override
    public int getArgNumber() { return 2; }

    @Override
    public double eval(double... args) { return Math.abs(Math.sin(args[0] / 90) * 40 - args[1]); }

    @Override
    public Statefulness statefulness() { return Statefulness.STATELESS; }   // the same numbers always give the same result
});
parser.parse("max(river(x, z) / 4, 60) - y", scope);
```

**Files** for `include`, from wherever you keep them:

```java
Parser parser = new Parser().includes(path -> Files.readString(folder.resolve(path)));
```

## Errors

They say the line and the column, and suggest the name you probably meant. For this text:

```
let hill = fbm(x / 120, z / 120, 4) * 30;
64 + hil - y
```

the message is:

```
  2: 6: Unknown variable: 'hil'. Did you mean 'hill'?
```
