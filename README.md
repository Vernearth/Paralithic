# Paralithic, Vernearth fork

A fork of [Paralithic](https://github.com/PolyhedralDev/Paralithic) 0.8.1 by Polyhedral Development, the library that turns math expressions into Java bytecode.

The original evaluates one formula. This fork has a new compiler, with a whole language for terrain, and it is faster on the expressions you already have. It is not made or supported by Polyhedral Development.

```rust
let p = repeat(xyz - vec3(0, 90, 0), 160);
let ring = arch(rotateY(p, 40), 30, 6 + noise(x / 9, y / 9, z / 9) * 2);
let ball = sphere(p - vec3(0, 34, 0), 11);
max(-sunion(ring, ball, 8), 64 - y)
```

This makes a stone arch with a ball melted into it, every 160 blocks, over flat ground.

## What is new

- **A real language:** variables, blocks, `if`, loops, your own functions and files to include.
- **Vectors and curves:** `vec3`, `repeat`, `twist`, `bend`, and heights that follow the points you write.
- **3D shapes** that join and melt together: spheres, boxes, rings, arches, cones and more.
- **Noise built in:** `noise`, `fbm`, `ridged`, `billow`, `erosion` and cells, different in every world.
- **Ready landscapes** with `include "recipes"`: hills, mesa, canyon, fjord, karst, archipelago, volcano, floating islands, overhanging cliff and natural arch.
- **Several results from one text** with `out`, so terrain and caves can share the same calculation.
- **World files:** maps, regions, rivers, and rules that choose biomes, ground and plants. [Our fork of Terra](https://github.com/Vernearth/Terra) uses them.
- **Clear errors:** the line, the column, and the name you probably meant.
- **A look inside:** the value of every variable, and what each one costs.

Below, one of the [ready landscapes](https://github.com/Vernearth/Terra/blob/main/docs/showcase.md#ready-landscapes) in our fork of Terra. It is `karst(xyz, 66, 70, 60)`.

![Karst towers](https://raw.githubusercontent.com/Vernearth/Terra/main/docs/images/landscape-karst.jpg)

- **[Examples](docs/examples.md):** more than twenty terrains to copy, and the Java code to run them.
- **[The language](docs/language.md):** everything it has.

The tests run the examples of both pages.

What else the language and the compiler have, all in [docs/language.md](docs/language.md):

- **Modes.** `new Parser().mode(Mode.FAST)` or `ULTRA` gives up the last digits for speed; `ultra { ... }` does it for a part of an expression.
- **Values to try.** `param height = 40 in 10..80;` is a constant that the program can change, with `Params`.
- **Names in a profiler.** The generated classes and methods are called as the text: `map_height_<hash>`, `gullies_3`. `new Parser().name("terrain")` names the others.
- **Reports.** `expression.report()` says which lines cost the most and what would be faster, `expression.warnings()` what is probably a mistake.
- **Sharing.** Expressions that calculate the same have one class.

## Performance

Nanoseconds for each block of a chunk, with `./gradlew bench benchLegacy`. A noise here is two sines.

| Terrain | 0.8.1 | This fork | |
|---|---|---|---|
| Flat | 3.0 | 1.1 | 2.7x |
| Hills: 1 noise | 52.6 | 13.3 | 4.0x |
| Mountains: 4 noises | 148.5 | 20.9 | 7.1x |
| Overhangs: 1 noise of x and z, 2 with y | 161.6 | 122.6 | 1.3x |

In Terra, on our own packs, calculating the noise of a chunk became 1.2x to 8x faster. The largest pack went from 16.3 ms to 2.0 ms.

Where it comes from:

- **What does not change with height is kept for the whole column**, instead of being calculated for each block.
- **What is written twice is calculated once.**
- **A noise that would be multiplied by zero is skipped.**

The gain depends on the expression: the more of it that changes with `y`, the smaller it is. Only the original 0.8.1 was compared, not Paralithic 2.

## Old expressions

They still work. The tests compare thousands of random expressions with the published 0.8.1, and results only differ by rounding.

## Usage

```java
Parser parser = new Parser();
Scope scope = new Scope();
scope.addInvocationVariable("x"); // values are passed in the order they are added
scope.create("y", 3);             // a constant
Expression expression = parser.parse("x * 4 + pow(2, y)", scope);
expression.evaluate(3); // 20
```

For a terrain, `parser.inner("y")` says what changes fastest, and with a `KeyedContext` everything else is kept for the column. `parser.compile` gives the outputs, the variables, their values and what each costs.

## Building

```sh
./gradlew test publishToMavenLocal
```

Then use `io.github.vernearth:paralithic:1.2.0` from `mavenLocal()`. It runs on Java 21 or newer.

## License

[MIT](LICENSE), like the original. Copyright dfsek; changes in this fork are by Vernearth.
