# <img src="assets/equibytes.svg" alt="" width="54" height="54" align="absmiddle"> Equibytes

**Same contents to same bytes.**

[![Clojars Project](https://img.shields.io/clojars/v/org.clojars.roklenarcic/equibytes.svg)](https://clojars.org/org.clojars.roklenarcic/equibytes)

Equibytes turns Clojure data structures into deterministic, collision-resistant
bytes for hashing, cache keys, content addressing, deduplication, and payload
signing. It is a zero-dependency, high-performance canonical byte serializer
built in Java for one-way hashing and comparison rather than deserialization.

## Why Equibytes?

Computing a reliable hash over a Clojure data structure has several pitfalls
that are easy to overlook with `pr-str`, JSON, or general-purpose serializers
such as Nippy or Transit:

- **Unstable collection ordering:** `{:a 1 :b 2}` and `{:b 2 :a 1}` can
  serialize differently, a map's iteration order changes when it crosses the
  8-key `array-map` → `hash-map` threshold, and nested maps and sets inherit
  the same instability. Converting to `sorted-map` or `sorted-set` fails when
  entries contain `nil`, maps/sets, or mixed types that are not `Comparable`.
- **Distinct concrete sequence types:** `[1 2]`, `'(1 2)`, `(lazy-seq [1 2])`,
  `MapEntry`, and `java.util.ArrayList` compare equal under `=`, yet produce
  different output under `pr-str`, EDN, or Nippy.
- **Numeric representation differences:** `1`, `(int 1)`, `1N`, `1.0`, and
  `1.00M` represent the same value, as do `-0.0` and `0.0`, or `0.1`, `0.1M`,
  and `1/10`; floating-point formatting in `Double.toString` also changed in
  JDK 19. Conversely, coercing numbers to `double` introduces false collisions
  (`9007199254740992` vs. `9007199254740993`, or `1/3` vs. `0.3333333333333333`).
- **Type and framing collisions:** Formats such as JSON conflate `:foo` with
  `"foo"`, `[]` with `#{}`, and `defrecord`s with plain maps (or distinct
  record classes with identical fields). Unframed concatenation blurs
  boundaries such as `["a" "bc"]` vs. `["ab" "c"]`.
- **Serialization overhead:** General-purpose serializers emit round-trip
  metadata and materialize full strings or byte arrays before you can feed them
  to a `MessageDigest`.

Equibytes addresses all of these with a compact, strictly prefix-free wire
format: unordered collections are ordered by their canonical bytes (never via
`Comparable`), finite numbers are reduced to exact rationals with cross-JDK
Schubfach float normalization, and a Java core with `ClassValue` dispatch
streams directly to a `MessageDigest` or `OutputStream` on JDK 11+ with zero
dependencies beyond Clojure itself.

## Usage

```clojure
(require '[equibytes.core :as eb])
(import '[java.security MessageDigest]
        '[java.util Arrays])

;; Different representations, same contents -> identical bytes:
(Arrays/equals
  (eb/serialize {:b [1 2] :a #{0.1M :x}})
  (eb/serialize (sorted-map :a #{1/10 :x} :b '(1.0 2N))))
;; => true

;; Stream directly to a MessageDigest or OutputStream:
(let [md (MessageDigest/getInstance "SHA-256")]
  (eb/write-to md {:b [1 2] :a #{0.1M :x}})
  (.digest md))

;; Include metadata (ignored by default, matching Clojure's =):
(eb/serialize (with-meta [1 2] {:tag :v}) {:include-meta? true})

;; Pick a numeric equivalence policy (:value [default], :clojure, or :strict):
;; :value   — transitive == across all numeric types (1 = (int 1) = 1.0 = 1M)
;; :clojure — Clojure = categories (1 = (int 1) = 1N, but 1 ≠ 1.0 ≠ 1M ≠ 1/2)
;; :strict  — concrete JVM numeric types & BigDecimal scale ((int 1) ≠ 1, 1.0M ≠ 1.00M)
(eb/serialize {:a 1.0} {:numbers :clojure})

;; Custom encoders (pre-compiled with ClassValue cache for repeated use):
(deftype Point [x y])
(def opts
  (eb/options {:encoders {Point (fn [^Point p] [(.-x p) (.-y p)])}}))

(eb/serialize (->Point 1 2) opts)
```

## Supported Types

- `nil`, booleans, characters, strings, keywords, symbols
- All Clojure & Java numeric types (`Byte`, `Short`, `Integer`, `Long`, `BigInt`,
  `BigInteger`, `Float`, `Double`, `Ratio`, `BigDecimal`) with configurable
  `:numbers` policy: `:value` (default, transitive `==` via reduced rationals),
  `:clojure` (Clojure `=` categories), or `:strict` (concrete JVM numeric types)
- Sequential collections (`vector`, `list`, `seq`, `MapEntry`, `java.util.Map$Entry`, `PersistentQueue`, `java.util.List`)
- Unordered collections (`map`, `set`, `sorted-map`, `sorted-set`, `java.util.Map`,
  `java.util.SortedMap`, `java.util.Set`, `java.util.SortedSet`)
- `defrecord` (separated from plain maps and distinct by class)
- `UUID`, `java.util.Date` / `java.sql.Timestamp`, `java.time.*` (`Instant`,
  `LocalDate`, `LocalTime`, `LocalDateTime`, `OffsetDateTime`, `OffsetTime`,
  `ZonedDateTime`, `ZoneId`/`ZoneOffset`, `Duration`, `Period`, `Year`,
  `YearMonth`, `MonthDay`)
- `Enum`, `Pattern`, `URI`, `Class`, currently interned `Var`, `TaggedLiteral`, `ReaderConditional`
- All Java primitive arrays (`byte[]`..`double[]`) and `Object[]`

## Notes & Caveats

- **Canonical equivalence contract:** Deterministic byte serialization defines
  a reflexive, symmetric, and transitive equivalence relation. Where Clojure's
  `=` or Java's `.equals` is non-symmetric, non-transitive, or
  comparator-dependent, Equibytes intentionally follows value-based canonical
  equivalence instead:
  - **Custom-comparator sorted collections** (`sorted-map-by`, `sorted-set-by`,
    `TreeMap`, `TreeSet`): elements and map entries are canonicalized by their
    own values, ignoring comparator-defined equivalence (e.g., case-insensitive
    sorted maps containing `"a"` vs `"A"` serialize distinctly).
  - **Lossy numeric `compare` in sorted collections:** `sorted-set`/`sorted-map`
    rely on `RT.compare`, which can coerce `Ratio` to `double` (making
    `(sorted-set 1/3)` equal to `(sorted-set 0.3333333333333333)` under `=`),
    whereas Equibytes keeps distinct rationals distinct (`1/3` ≠
    `0.3333333333333333`).
  - **Asymmetric `Date` vs `Timestamp`:** Java's `Date.equals(Timestamp)`
    ignores sub-millisecond nanoseconds (while `Timestamp.equals(Date)` is
    always `false`). Equibytes encodes both as `(epochSecond, nano)` under one
    canonical tag, so they match if and only if they represent the exact same
    instant including nanoseconds.
- **Cross-JDK floating-point stability:** Finite `Float` and `Double` values are
  canonicalized via a built-in Schubfach (shortest round-trip decimal) encoder
  matching JDK 19+ (`Double.toString` / JDK-4511638) before reduction to a
  rational $p/q$, so canonical bytes are identical across JDK 11+ JVMs.
- **`BigDecimal` scale limit:** Under the default `:numbers :value` policy,
  non-zero `BigDecimal` values are expanded to reduced rationals; by default,
  stripped scales with `|scale| > 100000` throw `IllegalArgumentException` to
  prevent huge `BigInteger` allocations from compact exponential literals.
  Override with `:max-bigdecimal-scale` in `opts` or `equibytes.core/options`
  (accepted without effect under `:clojure` and `:strict`, where `BigDecimal` is
  not expanded to a rational).
- **Recursive traversal & cycles:** Like Clojure's `=`, `hash`, and `pr-str`,
  serialization recurses on the JVM call stack without an artificial nesting
  limit; cyclic mutable Java structures or infinitely recursive custom encoders
  throw `StackOverflowError` (custom encoders that directly return their input
  object fail immediately with `IllegalArgumentException`).
- **Custom encoders:** Custom `:encoders` are intended for domain types
  (`deftype`s, Java classes, user interfaces, custom `Map$Entry` subtypes, etc.).
  Registering encoders for primitives, arrays, `IMeta` types, records, dates,
  built-in scalars/value types, standard JDK `Map`/`List`/`Set`/`Map$Entry` or
  Clojure collections, or broad types such as `Object`, `IFn`, `IType`,
  `IProxy`, `Comparable`, `Map`, `List`, `Set`, `Queue`, `Deque`, and
  `Map$Entry` is disallowed and throws `IllegalArgumentException`.

## Development

The public namespace is `equibytes.core`, Java sources live under `java/equibytes/`,
and tests live under `test/equibytes/`.

```sh
clojure -T:build javac     # Compile Java sources into target/classes
clojure -T:build test      # Compile Java sources and run tests
clojure -T:build coverage  # Run tests with JaCoCo Java coverage (HTML/XML/CSV in target/coverage)
clojure -X:test            # Run tests (expects compiled target/classes)
clojure -T:build ci        # Run tests and build target/equibytes-0.1.<commit-count>.jar
```

The build version is derived from the number of commits reachable from `HEAD`,
so building the JAR requires Git metadata to be available.

To build and publish the JAR to Clojars, set `CLOJARS_USERNAME` to your Clojars
username and `CLOJARS_PASSWORD` to your deploy token, then run
`clj -T:build deploy`.

## Benchmarks

Criterium `quick-benchmark` mean latencies on OpenJDK 25.0.5 / Clojure 1.12.2
(Apple Silicon, 14 CPUs) comparing Equibytes against Nippy `3.10.1` and
Charred `1.044` (using Charred's pre-built `write-json-fn`).

Only Equibytes canonicalizes values (sorting map keys by canonical bytes and
normalizing numbers to reduced rationals); Nippy and Charred serialize maps in
raw iteration order and emit raw IEEE 754 doubles or JSON strings.

### Serialize to `byte[]` / `String`

| Payload | Equibytes | Nippy `fast-freeze` | Nippy `freeze` | Charred → UTF-8 bytes | Charred → `String` |
| --- | ---: | ---: | ---: | ---: | ---: |
| **small-map** (6 keys) | **0.24 µs** (92 B) | 0.26 µs (87 B) | 0.28 µs (91 B) | 1.02 µs (103 B) | 0.88 µs |
| **medium-nested** (25 nested maps) | 11.8 µs (4,507 B) | 9.48 µs (2,715 B) | **9.42 µs** (2,719 B) | 19.3 µs (4,744 B) | 19.5 µs |
| **large-500-maps** (500 × 8-key maps) | 182.6 µs (83,224 B) | **133.8 µs** (52,651 B) | 172.6 µs (14,206 B\*) | 277.5 µs (87,500 B) | 274.9 µs |
| **wide-200-map** (1 × 200-key map) | 14.6 µs (3,392 B) | 8.96 µs (3,323 B) | **8.85 µs** (3,327 B) | 12.6 µs (3,725 B) | 12.3 µs |
| **numeric-1000** (500 longs + 500 `0.1*i` doubles) | 16.3 µs (6,539 B) | **8.37 µs** (5,738 B) | 8.44 µs (5,742 B) | 29.5 µs (6,793 B) | 30.3 µs |

\*Default `nippy/freeze` applies LZ4 compression on larger payloads; Nippy `3.10.1` also deduplicates repeated keywords/strings within a payload.

### End-to-End SHA-256 Hashing

| Payload | Equibytes (`write-to`) | Nippy `fast-freeze` + MD | Nippy `freeze-to-out!` stream | Charred bytes + MD | Charred stream |
| --- | ---: | ---: | ---: | ---: | ---: |
| **small-map** | **0.35 µs** | 0.47 µs | 0.50 µs | 1.06 µs | 1.09 µs |
| **medium-nested** | 12.9 µs | **10.6 µs** | 24.1 µs | 19.2 µs | 18.8 µs |
| **large-500-maps** | 194.7 µs | **163.1 µs** | 340.5 µs | 289.0 µs | 272.3 µs |
| **wide-200-map** | 15.9 µs | **9.90 µs** | 12.6 µs | 14.0 µs | 14.0 µs |
| **numeric-1000** | 18.4 µs | **10.5 µs** | 24.6 µs | 32.8 µs | 32.7 µs |

Equibytes is faster than Charred across typical nested, small, and numeric
payloads, faster than Nippy on small cache-key maps, and within ~1.2–1.35× of
`nippy/fast-freeze` on medium and large nested maps—while sorting every map
canonically, normalizing floats to exact rationals, and streaming directly into
a `MessageDigest` without buffering the full output.
