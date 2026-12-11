# Equibytes

Equibytes is a Clojure library for canonical byte serialization (intended for
hashing and deterministic byte comparison, not deserialization). Supported
values that compare equal under Clojure's `=` (and transitive numeric `==`)
produce identical byte representations—for example, `[1 2]` and `'(1 2)`,
`{:a 1 :b 2}` and `{:b 2 :a 1}`, or `0.1`, `0.1M`, and `1/10`.

## Usage

```clojure
(require '[equibytes.core :as eb])

(eb/serialize {:b [1 2] :a #{0.1M :x}})
;; => #object["[B" ...]

;; Include metadata (ignored by default):
(eb/serialize (with-meta [1 2] {:tag :v}) {:include-meta? true})

;; Stream directly to an OutputStream or MessageDigest:
(let [md (java.security.MessageDigest/getInstance "SHA-256")]
  (eb/write-to md {:a 1 :b 2})
  (.digest md))
```

## Development

The public namespace is `equibytes.core`, Java sources live under `java/equibytes/`,
and tests live under `test/equibytes/`.

```sh
clojure -T:build javac  # Compile Java sources into target/classes
clojure -T:build test   # Compile Java sources and run tests
clojure -X:test         # Run tests (expects compiled target/classes)
clojure -T:build ci     # Run tests and build the JAR
```
