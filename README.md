# Equibytes

Equibytes is a Clojure library for canonical byte serialization (intended for
hashing and deterministic byte comparison, not deserialization). Supported
values that compare equal under Clojure's `=` (and transitive numeric `==`)
produce identical byte representations—for example, `[1 2]` and `'(1 2)`,
`{:a 1 :b 2}` and `{:b 2 :a 1}`, or `0.1`, `0.1M`, and `1/10`.

## Supported Types

- `nil`, booleans, characters, strings, keywords, symbols
- All Clojure & Java numeric types (`Byte`, `Short`, `Integer`, `Long`, `BigInt`,
  `BigInteger`, `Float`, `Double`, `Ratio`, `BigDecimal`) with transitive `==`
  semantics via reduced rationals
- Sequential collections (`vector`, `list`, `seq`, `MapEntry`, `java.util.Map$Entry`, `PersistentQueue`, `java.util.List`)
- Unordered collections (`map`, `set`, `sorted-map`, `sorted-set`, `java.util.Map`,
  `java.util.SortedMap`, `java.util.Set`, `java.util.SortedSet`)
- `defrecord` (separated from plain maps and distinct by class)
- `UUID`, `java.util.Date` / `java.sql.Timestamp`, `java.time.*` (`Instant`,
  `LocalDate`, `LocalTime`, `LocalDateTime`, `OffsetDateTime`, `OffsetTime`,
  `ZonedDateTime`, `ZoneId`/`ZoneOffset`, `Duration`, `Period`, `Year`,
  `YearMonth`, `MonthDay`)
- `Enum`, `Pattern`, `URI`, `Class`, interned `Var`, `TaggedLiteral`, `ReaderConditional`
- All Java primitive arrays (`byte[]`..`double[]`) and `Object[]`

## Usage

```clojure
(require '[equibytes.core :as eb])

(eb/serialize {:b [1 2] :a #{0.1M :x}})
;; => #object["[B" ...]

;; Include metadata (ignored by default):
(eb/serialize (with-meta [1 2] {:tag :v}) {:include-meta? true})

;; Custom encoders (pre-compiled with ClassValue cache for repeated use):
(deftype Point [x y])
(def opts
  (eb/options {:encoders {Point (fn [^Point p] [(.-x p) (.-y p)])}}))

(eb/serialize (->Point 1 2) opts)

;; Stream directly to an OutputStream or MessageDigest:
(let [md (java.security.MessageDigest/getInstance "SHA-256")]
  (eb/write-to md {:a 1 :b 2} opts)
  (.digest md))
```

## Notes & Caveats

- **Cross-JDK floating-point stability:** Finite `Float` and `Double` values are
  canonicalized via a built-in Schubfach (shortest round-trip decimal) encoder
  matching JDK 19+ (`Double.toString` / JDK-4511638) before reduction to a
  rational $p/q$, so canonical bytes are identical across JDK 11+ JVMs.
- **`BigDecimal` scale limit:** Non-zero `BigDecimal` values are expanded to
  reduced rationals; by default, stripped scales with `|scale| > 100000` throw
  `IllegalArgumentException` to prevent huge `BigInteger` allocations from
  compact exponential literals. Override with `:max-bigdecimal-scale` in `opts`
  or `equibytes.core/options`.
- **Custom encoders:** Custom `:encoders` are intended for domain types
  (`deftype`s, Java classes, user interfaces, custom `Map$Entry` subtypes, etc.).
  Registering encoders for primitives, arrays, `IMeta` types, records, dates,
  built-in scalars/value types, standard JDK/Clojure collections, or broad types
  such as `Object`, `IFn`, `IType`, `IProxy`, `Comparable`, `Map`, `List`, `Set`,
  and `Map$Entry` is disallowed and throws `IllegalArgumentException`.

## Development

The public namespace is `equibytes.core`, Java sources live under `java/equibytes/`,
and tests live under `test/equibytes/`.

```sh
clojure -T:build javac     # Compile Java sources into target/classes
clojure -T:build test      # Compile Java sources and run tests
clojure -T:build coverage  # Run tests with JaCoCo Java coverage (HTML/XML/CSV in target/coverage)
clojure -X:test            # Run tests (expects compiled target/classes)
clojure -T:build ci        # Run tests and build equibytes-0.1.<commit-count>.jar
```

The build version is derived from the number of commits reachable from `HEAD`,
so building the JAR requires Git metadata to be available.
