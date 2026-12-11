# Equibytes

Equibytes is a Clojure library for canonical byte serialization of Clojure values, intended to feed hashing and other deterministic byte-processing pipelines.

## Core Goal & Invariants

1. **Equality preservation (primary invariant):** For any supported values `a` and `b`, if `(= a b)` is true in Clojure, their serialized byte representations MUST be identical.
2. **Transitive, value-based equivalence:** Where Clojure's `=` or `==` has identity-based or non-transitive quirks (e.g. Java collections holding mixed integer boxes, `NaN`, or lossy `double` coercion in `==`), Equibytes enforces a clean, transitive, value-based equivalence relation that is a superset of Clojure `=`.
3. **Collision resistance (framing & typing):** Semantically or structurally distinct values MUST NOT collide due to ambiguous framing or missing type tags (e.g. `["a" "bc"]` vs `["ab" "c"]`, `:a/b` vs `"a/b"`, `[]` vs `nil` vs `{}` vs `#{}`, records vs plain maps).
4. **Non-goal — Deserialization:** Deserialization is explicitly out of scope. Output only needs to be a deterministic, collision-resistant canonical byte representation, so formats and optimizations do not need to support round-tripping or preserve concrete types that serialize identically.

## Canonicalization Semantics

Unlike general-purpose serializers such as Nippy, Equibytes canonicalizes values by mathematical/logical value rather than JVM representation or iteration order:

- **Unordered collections (maps & sets):**
  - Output MUST be independent of insertion/iteration order and concrete implementation (`hash-map`, `array-map`, `sorted-map`, `java.util.Map`, `java.util.SortedMap`; `hash-set`, `sorted-set`, `java.util.Set`, `java.util.SortedSet`). Nested unordered collections must also serialize canonically.
  - **Do not use `Comparable` or Clojure's `compare` for ordering:** Collections may contain `nil`, non-`Comparable` values (such as maps or sets), or heterogeneous types, and sorted maps/sets (both Clojure and Java `SortedMap`/`SortedSet`) may carry custom comparators handling `nil`, mixed types, or non-canonical orders. Never trust a sorted collection's iteration order as canonical; order purely on serialized representations (e.g., unsigned lexicographical ordering of each element's or entry's canonical bytes).
- **Sequential collections:**
  - Vectors, lists, seqs, queues, `MapEntry`, `java.util.List`, etc. that compare equal under `=` (e.g. `[1 2]`, `'(1 2)`, `(first {1 2})`, `(ArrayList. [1 2])`) MUST produce identical bytes.
- **Records (`defrecord` / `clojure.lang.IRecord`):**
  - MUST be distinguished from plain maps (detect `IRecord` before generic `Map`).
  - Encode both the concrete record class identity (e.g. class name) and its canonicalized map entries so `(->Foo 1)`, `(->Bar 1)`, and `{:a 1}` stay distinct, while equal records (including extra `assoc`'d keys in different insertion orders) serialize identically.
- **Numbers (transitive `==` semantics via reduced rationals):**
  - Canonicalize all finite numeric types (`Byte`, `Short`, `Integer`, `Long`, `BigInt`, `BigInteger`, `Float`, `Double`, `Ratio`, `BigDecimal`) into a reduced rational $p/q$ ($q \ge 1$, $\gcd(|p|, q) = 1$, $0$ as $0/1$), plus dedicated canonical encodings for `+Infinity`, `-Infinity`, and `NaN`.
  - **Floating-point normalization:** Widen `Float` to `Double` first (`doubleValue()`, preserving Clojure `=`/`==` between `Float` and `Double`), then map finite `Double` values via Java's shortest round-trip decimal (`Double.toString(d)` / `BigDecimal.valueOf(d)`) before reducing to $p/q$ (with a fast path directly to integer encoding for exact integer doubles with $|d| \le 2^{53}$).
  - Because `Double.toString` is injective on distinct finite `double`s, this preserves zero collisions within any single numeric type while aligning decimal literals across types: `1`, `(int 1)`, `1N`, `1.0`, `(float 1.0)`, `1M`, `1.00M` all match (`1/1`); `0.5`, `(float 0.5)`, `1/2`, `0.5M` all match (`1/2`); `-0.0`, `0.0`, `0`, `0M` all match (`0/1`); `0.1`, `0.1M`, and `1/10` all match (`1/10`).
  - Unlike Clojure's `==`, avoid lossy `double` coercion (which breaks transitivity): distinct longs above $2^{53}$ (`9007199254740992` vs `9007199254740993`), `(+ 0.1 0.2)` vs `0.3`/`0.3M`, `(float 0.1)` vs `(double 0.1)`, and `1/3` vs `0.3333333333333333` all stay distinct.
- **Metadata (`meta`):**
  - Ignored by default (matching Clojure `=`).
  - Support an opt-in configuration knob allowing callers to include metadata in the canonical output (recursively canonicalized, treating `nil` metadata the same as absent metadata).
- **Other / Unresolved types:**
  - Handling of `deftype` (`IType`), dates/instants, UUIDs, byte/primitive arrays, and other custom Java/Clojure types is intentionally left unresolved for now.
  - Do not blindly reflect over `deftype` fields (private/mutable cache fields and custom `equals` implementations can violate equality preservation).
  - Fail clearly on unsupported types rather than emitting ambiguous bytes, and expect to add an explicit extensibility mechanism later if needed.

## Architecture & Performance

- **Clojure + Java:** Java may be used alongside Clojure where it meaningfully improves throughput, allocation overhead, or byte-level manipulation (e.g., buffer writing, fast rational normalization, unsigned byte comparison/sorting). If Java sources are added, wire compilation into `deps.edn` and `build.clj`.
- **Public API namespace:** `equibytes.core` (`src/equibytes/core.clj`).
- **Tests:** Live under `test/equibytes/`.

## Development Commands

```sh
clojure -X:test       # Run tests
clojure -T:build ci   # Run tests and build the JAR
```

## Testing Guidelines

- Verify the equality invariant across equivalent representations: mixed numeric types (integers, floats/doubles, `-0.0`/`+0.0`, `Ratio`, `BigDecimal` across scales, including `0.1` = `0.1M` = `1/10`), sequential types (including `MapEntry` and `java.util.List`), maps/sets across insertion orders and implementations (including `sorted-map`/`sorted-set` and Java `SortedMap`/`SortedSet` with custom comparators, `nil`, and heterogeneous values), nested unordered collections, records with differing extra-key insertion orders, and metadata ignored by default vs. included when enabled.
- Verify structural/type separation for non-equal pairs: framing boundaries (`["ab" "c"]` vs `["a" "bc"]`), keyword/symbol namespace boundaries, records vs. plain maps vs. different record classes, numeric edge cases (`9007199254740992` vs `9007199254740993`, `(float 0.1)` vs `(double 0.1)`, `(+ 0.1 0.2)` vs `0.3M`, `1/3` vs `0.3333333333333333`, `±Infinity`, `NaN`), and empty collections (`nil` vs `[]` vs `{}` vs `#{}`).
- Prefer concise Clojure tests: compare whole structures in a single `is` where possible, and use `are` for tabular checks.
