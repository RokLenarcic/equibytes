# Equibytes

Equibytes is a Clojure library for canonical byte serialization of Clojure values, intended to feed hashing and other deterministic byte-processing pipelines.

## Core Goal & Invariants

1. **Canonical equivalence (primary invariant):** Equibytes enforces a reflexive, symmetric, and transitive value-based equivalence relation aligned with Clojure's `=` and transitive numeric `==` (via reduced rationals). Where Clojure's `=` or Java's `.equals` is identity-based, non-symmetric, non-transitive, or comparator-dependent (e.g., Java collections holding mixed integer boxes, `NaN`, lossy `double` coercion in `==` or `RT.compare` in sorted collections, custom-comparator sorted collections, or asymmetric `Date.equals(Timestamp)`), Equibytes intentionally follows value-based canonical equivalence instead.
2. **Collision resistance (framing & typing):** Semantically or structurally distinct values MUST NOT collide due to ambiguous framing or missing type tags (e.g. `["a" "bc"]` vs `["ab" "c"]`, `:a/b` vs `"a/b"`, `[]` vs `nil` vs `{}` vs `#{}`, records vs plain maps).
3. **Non-goal — Deserialization:** Deserialization is explicitly out of scope. Output only needs to be a deterministic, collision-resistant canonical byte representation, so formats and optimizations do not need to support round-tripping or preserve concrete types that serialize identically.

## Canonicalization Semantics

Unlike general-purpose serializers such as Nippy, Equibytes canonicalizes values by mathematical/logical value rather than JVM representation or iteration order:

- **Unordered collections (maps & sets):**
  - Output MUST be independent of insertion/iteration order and concrete implementation (`hash-map`, `array-map`, `sorted-map`, `java.util.Map`, `java.util.SortedMap`; `hash-set`, `sorted-set`, `java.util.Set`, `java.util.SortedSet`). Nested unordered collections must also serialize canonically.
  - **Do not use `Comparable` or Clojure's `compare` for ordering:** Collections may contain `nil`, non-`Comparable` values (such as maps or sets), or heterogeneous types, and sorted maps/sets (both Clojure and Java `SortedMap`/`SortedSet`) may carry custom comparators handling `nil`, mixed types, or non-canonical orders. Never trust a sorted collection's iteration order as canonical; order purely on serialized representations (e.g., unsigned lexicographical ordering of each element's or entry's canonical bytes).
- **Sequential collections:**
  - Vectors, lists, seqs, queues, `MapEntry`, `java.util.Map$Entry`, `java.util.List`, etc. that compare equal under `=` (e.g. `[1 2]`, `'(1 2)`, `(first {1 2})`, `(Map/entry 1 2)`, `(ArrayList. [1 2])`) MUST produce identical bytes.
- **Records (`defrecord` / `clojure.lang.IRecord`):**
  - MUST be distinguished from plain maps (detect `IRecord` before generic `Map`).
  - Encode both the concrete record class identity (e.g. class name) and its canonicalized map entries so `(->Foo 1)`, `(->Bar 1)`, and `{:a 1}` stay distinct, while equal records (including extra `assoc`'d keys in different insertion orders) serialize identically.
- **Numbers (configurable via `:numbers`: `:value` [default], `:clojure`, or `:strict`):**
  - **`:value` (default, transitive `==` via reduced rationals):**
    - Canonicalize all finite numeric types (`Byte`, `Short`, `Integer`, `Long`, `BigInt`, `BigInteger`, `Float`, `Double`, `Ratio`, `BigDecimal`) into a reduced rational $p/q$ ($q \ge 1$, $\gcd(|p|, q) = 1$, $0$ as $0/1$), plus dedicated canonical encodings for `+Infinity`, `-Infinity`, and `NaN`.
    - **Floating-point normalization:** Widen `Float` to `Double` first (`doubleValue()`, preserving Clojure `=`/`==` between `Float` and `Double`), then map finite `Double` values via a built-in Schubfach shortest round-trip decimal encoder matching JDK 19+ (`Double.toString(d)` / JDK-4511638) before reducing to $p/q$ (with zero-allocation fast paths for exact integers with $|d| \le 2^{53}$ and small exact dyadic fractions), ensuring identical bytes across JDK 11+ JVMs.
    - Because Schubfach shortest round-trip decimal encoding is injective on distinct finite `double`s, this preserves zero collisions within any single numeric type while aligning decimal literals across types: `1`, `(int 1)`, `1N`, `1.0`, `(float 1.0)`, `1M`, `1.00M` all match (`1/1`); `0.5`, `(float 0.5)`, `1/2`, `0.5M` all match (`1/2`); `-0.0`, `0.0`, `0`, `0M` all match (`0/1`); `0.1`, `0.1M`, and `1/10` all match (`1/10`).
    - Unlike Clojure's `==`, avoid lossy `double` coercion (which breaks transitivity): distinct longs above $2^{53}$ (`9007199254740992` vs `9007199254740993`), `(+ 0.1 0.2)` vs `0.3`/`0.3M`, `(float 0.1)` vs `(double 0.1)`, and `1/3` vs `0.3333333333333333` all stay distinct.
  - **`:clojure` (Clojure `=` categories):**
    - Separates the 4 Clojure numeric categories: `INTEGER` (`Byte`, `Short`, `Integer`, `Long`, `BigInt`, `BigInteger` → `TAG_INT`), `FLOATING` (`Float` widened to `Double` → `TAG_DOUBLE` IEEE-754 64-bit with `-0.0` → `0.0` and canonical `NaN`), `DECIMAL` (`BigDecimal` → `TAG_BIGDECIMAL` with stripped trailing zeros and canonical zero `(0, 0)`, without rational expansion), and `RATIO` (`Ratio` → `TAG_RATIO` sign-normalized and gcd-reduced, always kept distinct from `TAG_INT`).
  - **`:strict` (concrete JVM numeric types):**
    - Separates every concrete numeric type (`Byte`, `Short`, `Integer`, `Long`, `BigInt`, `BigInteger`, `Float`, `Double`, scale-preserving `BigDecimal`, and unreduced `Ratio`), matching Java `.equals` (including `-0.0` ≠ `0.0` and `1.0M` ≠ `1.00M`, while canonicalizing `NaN` bit patterns per float/double type).
  - Primitive arrays (`int[]`, `long[]`, `float[]`, `double[]`, etc.) are unaffected by `:numbers`.
- **Metadata (`meta`):**
  - Ignored by default (matching Clojure `=`).
  - Support an opt-in configuration knob allowing callers to include metadata in the canonical output (recursively canonicalized, treating `nil` metadata the same as absent metadata).
- **Additional built-in Java & Clojure value types:**
  - `java.util.UUID` (128-bit `msb`/`lsb`).
  - **Dates & time (two separate universes):**
    - Legacy `java.util.Date` universe (`Date`, `java.sql.Timestamp`, `java.sql.Date`, `java.sql.Time`) shares one tag encoded as `(epochSecond, nano)` (resolving Java's asymmetric `Date.equals(Timestamp)` while preserving sub-millisecond `Timestamp` nanos).
    - `java.time` universe (`Instant`, `LocalDate`, `LocalTime`, `LocalDateTime`, `OffsetDateTime`, `OffsetTime`, `ZonedDateTime`, `ZoneId`/`ZoneOffset`, `Duration`, `Period`, `Year`, `YearMonth`, `MonthDay`) keeps separate tags matching each type's `.equals` contract (and stays distinct from `java.util.Date`).
  - `java.lang.Enum` (by `getDeclaringClass().getName()` + `name()`), `java.util.regex.Pattern` (`pattern` + `flags`), `java.net.URI` (canonicalized to match `URI.equals`: lowercased scheme/host and uppercased `%XX` hex escapes on raw components; `java.net.URL` remains unsupported), `java.lang.Class`, interned `clojure.lang.Var` (non-interned vars fail), `clojure.lang.TaggedLiteral`, and `clojure.lang.ReaderConditional`.
  - **Java arrays:** All 8 primitive array types (`byte[]`, `boolean[]`, `short[]`, `char[]`, `int[]`, `long[]`, `float[]`, `double[]`, normalizing `-0.0` and `NaN` in float/double arrays) plus `Object[]` (tagged with array class name and recursively canonicalizing elements). Arrays are content-encoded and kept distinct from Clojure sequentials and across component types.
- **Extensibility & Unsupported types:**
  - Custom types (`deftype`, domain Java classes, user interfaces, custom `Map$Entry` subtypes, `Volatile`, `Optional`, `ArrayDeque`, etc.) are supported via explicit per-call `:encoders {Class (fn [x] canonical-value)}` in `opts` or a pre-compiled `(equibytes.core/options opts)` backed by `ClassValue`. No global protocol registry.
  - Custom encoders resolve in deterministic `exact class -> superclass -> most-specific interface (ties broken by BFS order)` order and emit a dedicated custom tag + matched class/interface name + recursively canonicalized projection.
  - Registering custom encoders for primitives, arrays, `IMeta` types, dates, built-in scalars/value types, standard JDK `Map`/`List`/`Set`/`Map$Entry` and Clojure collections, and broad structural interfaces (`Object`, `IFn`, `Comparable`, `Map`, `List`, `Set`, `Queue`, `Deque`, `Map$Entry`, etc.) is disallowed and throws `IllegalArgumentException`.
  - Mutable/reference types (`Atom`, `Ref`, `Agent`, `Volatile`, `Delay`, `Future`, `Promise`), `Optional*`, `java.net.URL`, plain `deftype`s, and functions remain unsupported by default and fail clearly with `IllegalArgumentException`. Do not blindly reflect over `deftype` fields.

## Architecture & Performance

- **Clojure + Java:** Core serialization lives in `java/equibytes/` (`ByteBuf`, `NumberEncoder`, `ValueEncoders`, `SerializerOptions`, `CanonicalSerializer`) using O(1) `ClassValue` + `tableswitch` dispatch (avoiding linear `instanceof` fanout), depth-indexed scratch buffers, and vectorized `Arrays.compareUnsigned` slice sorting. Java sources compile with `--release 11` via `build.clj` into `target/classes`.
- **Recursive traversal & no artificial nesting-depth guard:** Serialization recurses on the JVM call stack, matching Clojure's own `=`, `hash`, and `pr-str`. Equibytes intentionally does **not** impose an arbitrary `MAX_NESTING_DEPTH` guard or active-path cycle detector: because available JVM stack depends on `-Xss`, JIT vs. interpreter frames, and caller stack depth (e.g. web-server middleware already 100–300 frames deep), a fixed recursive depth guard cannot reliably guarantee `IllegalArgumentException` over `StackOverflowError`. Instead, keep recursive call frames slim (splitting map collection from emission, outlining cold tied-key / leaf / option paths, and falling back from `PersistentHashMap.kvreduce` to `RT.seq` at deep `SortFrame` depths), keep the O(1) immediate `projected == x` check for self-returning custom encoders, ensure `release()` cleans up active `SortFrame`s on `StackOverflowError`, and let cyclic structures or extreme nesting throw `StackOverflowError`.
- **Public API namespace:** `equibytes.core` (`src/equibytes/core.clj`) — `serialize`, `write-to`, `options`.
- **Tests:** Live under `test/equibytes/`.

## Development Commands

```sh
clojure -T:build javac     # Compile Java sources into target/classes
clojure -T:build test      # Compile Java sources and run tests
clojure -T:build coverage  # Run tests with JaCoCo Java coverage (HTML/XML/CSV in target/coverage)
clojure -X:test            # Run tests (expects compiled target/classes)
clojure -T:build ci        # Run tests and build the JAR
```

## Testing Guidelines

- Verify the equality invariant across equivalent representations: mixed numeric types (integers, floats/doubles, `-0.0`/`+0.0`, `Ratio`, `BigDecimal` across scales, including `0.1` = `0.1M` = `1/10`), sequential types (including `MapEntry` and `java.util.List`), maps/sets across insertion orders and implementations (including `sorted-map`/`sorted-set` and Java `SortedMap`/`SortedSet` with custom comparators, `nil`, and heterogeneous values), nested unordered collections, records with differing extra-key insertion orders, and metadata ignored by default vs. included when enabled.
- Verify structural/type separation for non-equal pairs: framing boundaries (`["ab" "c"]` vs `["a" "bc"]`), keyword/symbol namespace boundaries, records vs. plain maps vs. different record classes, numeric edge cases (`9007199254740992` vs `9007199254740993`, `(float 0.1)` vs `(double 0.1)`, `(+ 0.1 0.2)` vs `0.3M`, `1/3` vs `0.3333333333333333`, `±Infinity`, `NaN`), and empty collections (`nil` vs `[]` vs `{}` vs `#{}`).
- Prefer concise Clojure tests: compare whole structures in a single `is` where possible, and use `are` for tabular checks.
