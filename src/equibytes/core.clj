(ns equibytes.core
  "Canonical byte serialization for Clojure values."
  (:import [equibytes CanonicalSerializer]
           [java.io OutputStream]
           [java.security MessageDigest]))

(defn serialize
  "Returns a canonical byte array representing `x` such that values equal under
  Clojure's `=` (and transitive numeric `==`) produce identical byte sequences.

  Options map (optional):
  - `:include-meta?` (boolean, default `false`): when true, non-nil metadata on
    `IMeta` values is recursively included in the canonical byte output."
  (^bytes [x]
   (CanonicalSerializer/serialize x false))
  (^bytes [x {:keys [include-meta?]}]
   (CanonicalSerializer/serialize x (boolean include-meta?))))

(defn write-to
  "Writes the canonical byte representation of `x` directly to `sink`, which may
  be a `java.io.OutputStream` or a `java.security.MessageDigest`. Returns `sink`.

  Options map (optional):
  - `:include-meta?` (boolean, default `false`): when true, non-nil metadata on
    `IMeta` values is recursively included in the canonical byte output."
  ([sink x]
   (write-to sink x nil))
  ([sink x {:keys [include-meta?]}]
   (let [meta? (boolean include-meta?)]
     (cond
       (instance? OutputStream sink)
       (CanonicalSerializer/writeTo ^OutputStream sink x meta?)

       (instance? MessageDigest sink)
       (CanonicalSerializer/updateDigest ^MessageDigest sink x meta?)

       :else
       (throw (IllegalArgumentException.
                (str "Unsupported sink type (expected OutputStream or MessageDigest): "
                     (some-> sink class .getName))))))
   sink))
