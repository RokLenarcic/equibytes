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

- **Cross-JDK floating-point stability (JDK 11–18 vs. JDK 19+):** Finite `Float`
  and `Double` values outside exact integers ($|d| \le 2^{53}$) are canonicalized
  via `Double.toString(d)` before reduction to a rational $p/q$. In JDK 19
  ([JDK-4511638](https://bugs.openjdk.org/browse/JDK-4511638)), OpenJDK replaced
  its legacy decimal formatter with the Schubfach algorithm, which changes
  `Double.toString(d)` for certain values (for example, `1e23` formats as
  `"9.999999999999999E22"` on JDK 11–18 vs. `"1.0E23"` on JDK 19+). If you need
  byte-for-byte identical hashes for floating-point values across machines, run
  all processes on JDK 19+ (or all on JDK 11–18).
- **Custom encoders:** Custom `:encoders` are intended for domain types
  (`deftype`s, Java classes, user interfaces, custom `Map$Entry` subtypes, etc.).
  Registering encoders for primitives, arrays, `IMeta` types, dates, built-in
  scalars/value types, standard JDK/Clojure collections, or broad structural
  interfaces (`Object`, `IFn`, `Comparable`, `Map`, `List`, `Set`, `Map$Entry`)
  is disallowed and throws `IllegalArgumentException`.

## Development

The public namespace is `equibytes.core`, Java sources live under `java/equibytes/`,
and tests live under `test/equibytes/`.

```sh
clojure -T:build javac  # Compile Java sources into target/classes
clojure -T:build test   # Compile Java sources and run tests
clojure -X:test         # Run tests (expects compiled target/classes)
clojure -T:build ci     # Run tests and build equibytes-0.1.<commit-count>.jar
```

The build version is derived from the number of commits reachable from `HEAD`,
so building the JAR requires Git metadata to be available.
