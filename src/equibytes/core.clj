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

(defn- validate-options-map
  ^Map [opts]
  (doseq [k (keys opts)]
    (when-not (or (= k :include-meta?) (= k :encoders))
      (throw (IllegalArgumentException.
               (str "Unknown option key (expected :include-meta? or :encoders): " (pr-str k))))))
  (normalize-encoders (:encoders opts)))

(defn options
  "Compiles an immutable, thread-safe options object for repeated use with
  [[serialize]] and [[write-to]]. Custom `:encoders` are backed by a lock-free
  `ClassValue` inheritance cache; compile once (e.g. in a `def`) and reuse
  across calls when using `:encoders`.

  `opts` may be `nil`, an existing `SerializerOptions` instance, or a map with:
  - `:include-meta?` (boolean, default `false`): when true, non-nil metadata on
    `IObj` values is recursively included in the canonical byte output.
  - `:encoders` (map of `Class` -> `(fn [x] canonical-value)`): custom value
    projections checked in exact-class -> superclass -> interface order. Each
    encoded value is tagged with the matched class/interface name so custom
    types cannot collide with built-ins or each other. Custom encoders are
    disallowed for primitives, arrays, `IMeta` types, dates, built-in scalar
    and value types, standard JDK/Clojure collections, and broad structural
    interfaces (such as `Object`, `IFn`, `Comparable`, `Map`, `Set`, `List`,
    `Map$Entry`); user-defined `deftype`s, domain Java classes, user interfaces,
    and custom `Map$Entry` or collection subclasses are supported."
  ^SerializerOptions [opts]
  (cond
    (nil? opts) SerializerOptions/DEFAULT
    (instance? SerializerOptions opts) opts
    (map? opts) (let [encoders (validate-options-map opts)]
                  (SerializerOptions/compile (boolean (:include-meta? opts))
                                             encoders))
    :else (throw (IllegalArgumentException.
                   (str "Unsupported options (expected map, nil, or equibytes.core/options): "
                        (.getName (class opts)))))))

(defn- ->options
  ^SerializerOptions [opts]
  (cond
    (nil? opts) SerializerOptions/DEFAULT
    (instance? SerializerOptions opts) opts
    (map? opts) (let [encoders (validate-options-map opts)]
                  (SerializerOptions/ephemeral (boolean (:include-meta? opts))
                                               encoders))
    :else (throw (IllegalArgumentException.
                   (str "Unsupported options (expected map, nil, or equibytes.core/options): "
                        (.getName (class opts)))))))

(defn serialize
  "Returns a canonical byte array representing `x` such that values equal under
  Clojure's `=` (and transitive numeric `==`) produce identical byte sequences.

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

  Sequentials, arrays, strings, and distinct-key map values stream in bounded
  chunk buffers rather than materializing the full output in memory. Unordered
  sets (with >= 2 elements), map keys, and tied-key map values buffer their
  serialized entries in scratch memory to sort them before emitting.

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
