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

(defn- parse-numbers
  ^long [v]
  (case v
    (nil :value) SerializerOptions/NUMBER_POLICY_VALUE
    :clojure SerializerOptions/NUMBER_POLICY_CLOJURE
    :strict SerializerOptions/NUMBER_POLICY_STRICT
    (throw (IllegalArgumentException.
             (str ":numbers must be :value, :clojure, or :strict, got: "
                  (pr-str v))))))

(defn- validate-options-map
  ^Map [opts]
  (doseq [k (keys opts)]
    (when-not (or (= k :include-meta?)
                  (= k :encoders)
                  (= k :max-bigdecimal-scale)
                  (= k :numbers))
      (throw (IllegalArgumentException.
               (str "Unknown option key (expected :include-meta?, :encoders, :max-bigdecimal-scale, or :numbers): "
                    (pr-str k))))))
  (normalize-encoders (:encoders opts)))

(defn- build-options
  ^SerializerOptions [opts persistent?]
  (cond
    (nil? opts) SerializerOptions/DEFAULT
    (instance? SerializerOptions opts) opts
    (map? opts) (let [encoders (validate-options-map opts)
                      max-scale (parse-max-bigdecimal-scale (:max-bigdecimal-scale opts))
                      number-policy (parse-numbers (:numbers opts))]
                  (if persistent?
                    (SerializerOptions/compile (boolean (:include-meta? opts))
                                               encoders
                                               (int max-scale)
                                               (int number-policy))
                    (SerializerOptions/ephemeral (boolean (:include-meta? opts))
                                                 encoders
                                                 (int max-scale)
                                                 (int number-policy))))
    :else (throw (IllegalArgumentException.
                   (str "Unsupported options (expected map, nil, or equibytes.core/options): "
                        (.getName (class opts)))))))

(defn options
  "Compiles an immutable, thread-safe options object for repeated use with
  [[serialize]] and [[write-to]]. Custom `:encoders` are backed by a lock-free
  `ClassValue` inheritance cache; compile once (e.g. in a `def`) and reuse
  across calls when using `:encoders`.

  `opts` may be `nil`, an existing `SerializerOptions` instance, or a map with:
  - `:include-meta?` (default `false`): a truthy value recursively includes
    non-nil metadata on `IObj` values. Only `nil` and `false` disable it.
  - `:numbers` (default `:value`): numeric equivalence policy:
    - `:value`: transitive numeric `==` across all finite numeric types via
      reduced rationals (`1`, `(int 1)`, `1N`, `1.0`, `(float 1.0)`, `1M`,
      `1.00M` all match; `0.1`, `0.1M`, `1/10` all match; `-0.0`, `0.0`, `0`
      all match).
    - `:clojure`: Clojure `=` numeric categories (`INTEGER`: `Byte`/`Short`/
      `Integer`/`Long`/`BigInt`/`BigInteger`; `FLOATING`: `Float`/`Double`
      widened to IEEE-754 double with `-0.0` = `0.0` and canonical `NaN`;
      `DECIMAL`: value-normalized `BigDecimal` where `1.0M` = `1.00M` = `1M`;
      `RATIO`: reduced `Ratio` kept distinct from integers). `1` and `1.0`
      stay distinct, while `(int 1)`, `1`, and `1N` match.
    - `:strict`: concrete JVM numeric type separation matching Java `.equals`
      (`Byte`, `Short`, `Integer`, `Long`, `BigInt`, `BigInteger`, `Float`,
      `Double`, scale-preserving `BigDecimal`, and unreduced `Ratio` each stay
      distinct; `-0.0` ≠ `0.0` while `NaN` bit patterns canonicalize per type).
    Primitive arrays (`int[]`, `long[]`, `float[]`, `double[]`, etc.) are
    unaffected by `:numbers`.
  - `:max-bigdecimal-scale` (non-negative 32-bit integer, default `100000`):
    maximum allowed `|scale|` (after stripping trailing zeros) when expanding a
    non-zero `BigDecimal` into its canonical rational form under `:numbers :value`.
    Larger scales throw `IllegalArgumentException` rather than allocating huge
    `BigInteger`s. Accepted without effect under `:clojure` and `:strict`.
  - `:encoders` (map of `Class` -> `(fn [x] canonical-value)`): custom value
    projections checked in exact-class -> superclass -> most-specific interface
    (ties broken by BFS order) order. Each encoded value is tagged with the
    matched class/interface name so custom types cannot collide with built-ins
    or each other. Custom encoders are disallowed for primitives, arrays,
    `IMeta` types, records, dates, built-in scalar and value types, standard
    JDK `Map`/`List`/`Set`/`Map$Entry` and Clojure collections, and broad types
    such as `Object`, `IFn`, `IType`, `IProxy`, `Comparable`, `Map`, `Set`,
    `List`, `Queue`, `Deque`, and `Map$Entry`. User-defined `deftype`s, domain
    Java classes, user interfaces, and custom `Map$Entry` or collection
    subclasses are supported."
  ^SerializerOptions [opts]
  (build-options opts true))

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
   (CanonicalSerializer/serialize x (build-options opts false))))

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
   (let [resolved (build-options opts false)]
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
