(ns equibytes.core
  "Canonical byte serialization for Clojure values."
  (:import [equibytes CanonicalSerializer SerializerOptions]
           [java.io OutputStream]
           [java.security MessageDigest]
           [java.util Map]))

(set! *warn-on-reflection* true)

(defn- normalize-encoders
  ^Map [encoders]
  (cond
    (nil? encoders) nil
    (instance? Map encoders) encoders
    (map? encoders) (into {} (seq encoders))
    :else (throw (IllegalArgumentException.
                   (str ":encoders must be a map of Class -> fn, got: "
                        (.getName (class encoders)))))))

(defn- parse-max-bigdecimal-scale
  ^long [v]
  (cond
    (nil? v) SerializerOptions/DEFAULT_MAX_BIGDECIMAL_SCALE
    (and (integer? v) (<= 0 v Integer/MAX_VALUE)) (long v)
    :else (throw (IllegalArgumentException.
                   (str ":max-bigdecimal-scale must be a non-negative 32-bit integer, got: "
                        (pr-str v))))))

(defn- validate-options-map
  ^Map [opts]
  (doseq [k (keys opts)]
    (when-not (or (= k :include-meta?) (= k :encoders) (= k :max-bigdecimal-scale))
      (throw (IllegalArgumentException.
               (str "Unknown option key (expected :include-meta?, :encoders, or :max-bigdecimal-scale): "
                    (pr-str k))))))
  (normalize-encoders (:encoders opts)))

(defn options
  "Compiles an immutable, thread-safe options object for repeated use with
  [[serialize]] and [[write-to]]. Custom `:encoders` are backed by a lock-free
  `ClassValue` inheritance cache; compile once (e.g. in a `def`) and reuse
  across calls when using `:encoders`.

  `opts` may be `nil`, an existing `SerializerOptions` instance, or a map with:
  - `:include-meta?` (default `false`): a truthy value recursively includes
    non-nil metadata on `IObj` values. Only `nil` and `false` disable it.
  - `:max-bigdecimal-scale` (non-negative 32-bit integer, default `100000`):
    maximum allowed `|scale|` (after stripping trailing zeros) when expanding a
    non-zero `BigDecimal` into its canonical rational form. Larger scales throw
    `IllegalArgumentException` rather than allocating huge `BigInteger`s.
  - `:encoders` (map of `Class` -> `(fn [x] canonical-value)`): custom value
    projections checked in exact-class -> superclass -> interface order. Each
    encoded value is tagged with the matched class/interface name so custom
    types cannot collide with built-ins or each other. Custom encoders are
    disallowed for primitives, arrays, `IMeta` types, records, dates, built-in
    scalar and value types, standard JDK/Clojure collections, and broad types
    such as `Object`, `IFn`, `IType`, `IProxy`, `Comparable`, `Map`, `Set`,
    `List`, and `Map$Entry`. User-defined `deftype`s, domain Java classes,
    user interfaces, and custom `Map$Entry` or collection subclasses are supported."
  ^SerializerOptions [opts]
  (cond
    (nil? opts) SerializerOptions/DEFAULT
    (instance? SerializerOptions opts) opts
    (map? opts) (let [encoders (validate-options-map opts)
                      max-scale (parse-max-bigdecimal-scale (:max-bigdecimal-scale opts))]
                  (SerializerOptions/compile (boolean (:include-meta? opts))
                                             encoders
                                             (int max-scale)))
    :else (throw (IllegalArgumentException.
                   (str "Unsupported options (expected map, nil, or equibytes.core/options): "
                        (.getName (class opts)))))))

(defn- ->options
  ^SerializerOptions [opts]
  (cond
    (nil? opts) SerializerOptions/DEFAULT
    (instance? SerializerOptions opts) opts
    (map? opts) (let [encoders (validate-options-map opts)
                      max-scale (parse-max-bigdecimal-scale (:max-bigdecimal-scale opts))]
                  (SerializerOptions/ephemeral (boolean (:include-meta? opts))
                                               encoders
                                               (int max-scale)))
    :else (throw (IllegalArgumentException.
                   (str "Unsupported options (expected map, nil, or equibytes.core/options): "
                        (.getName (class opts)))))))

(defn serialize
  "Returns a canonical byte array representing `x` under Equibytes' transitive,
  value-based equivalence relation: aligned with Clojure's `=` and transitive
  numeric `==` (via reduced rationals), independent of unordered-collection
  iteration order or concrete implementation.

  Where Clojure's `=` or Java's `.equals` is non-symmetric, non-transitive, or
  comparator-dependent, Equibytes preserves a clean equivalence relation
  instead—for example, custom-comparator sorted collections compare by entry
  values rather than comparator equivalence, `1/3` stays distinct from
  `0.3333333333333333` even inside sorted collections, and `java.util.Date`
  matches `java.sql.Timestamp` only when both represent the exact same
  instant including sub-millisecond nanoseconds.

  `opts` may be `nil`, an options map, or a pre-compiled object returned by
  [[options]]."
  (^bytes [x]
   (CanonicalSerializer/serialize x SerializerOptions/DEFAULT))
  (^bytes [x opts]
   (CanonicalSerializer/serialize x (->options opts))))

(defn write-to
  "Streams the canonical byte representation of `x` directly to `sink`, which
  may be a `java.io.OutputStream` or a `java.security.MessageDigest`. Returns
  `sink`.

  Sequentials, arrays, strings, and distinct-key map values stream through
  bounded internal chunk buffers rather than materializing the full output in
  memory (pre-existing `byte[]` values and buffered sorted entries are
  forwarded directly to `sink` without extra copying). Unordered sets (with
  >= 2 elements), map keys, and tied-key map values buffer their serialized
  entries in scratch memory to sort them before emitting.

  Because bytes are flushed incrementally, if serialization fails midway (for
  example on an unsupported nested value), partial bytes may have already been
  written to `sink`.

  `opts` may be `nil`, an options map, or a pre-compiled object returned by
  [[options]]."
  ([sink x]
   (write-to sink x nil))
  ([sink x opts]
   (let [resolved (->options opts)]
     (cond
       (instance? OutputStream sink)
       (CanonicalSerializer/writeTo ^OutputStream sink x resolved)

       (instance? MessageDigest sink)
       (CanonicalSerializer/updateDigest ^MessageDigest sink x resolved)

       :else
       (throw (IllegalArgumentException.
                (str "Unsupported sink type (expected OutputStream or MessageDigest): "
                     (if (nil? sink) "null" (.getName (class sink))))))))
   sink))
