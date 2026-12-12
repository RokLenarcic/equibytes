(ns equibytes.core-test
  (:require [clojure.test :refer [deftest is testing are]]
            [equibytes.core :as eb])
  (:import [clojure.lang Atom Delay IFn IMeta IObj IPersistentMap IPersistentSet IProxy IRecord IType
                         MapEntry PersistentQueue Ratio Sequential Symbol Var Volatile]
           [equibytes CanonicalSerializer SerializerOptions]
           [java.io ByteArrayInputStream ByteArrayOutputStream Closeable Flushable IOException OutputStream Serializable]
           [java.lang AutoCloseable]
           [java.math BigDecimal BigInteger]
           [java.net URI URL]
           [java.nio ByteBuffer]
           [java.security MessageDigest]
           [java.sql Timestamp]
           [java.time DayOfWeek Duration Instant LocalDate LocalDateTime LocalTime
                      MonthDay OffsetDateTime OffsetTime Period Year YearMonth
                      ZoneId ZoneOffset ZonedDateTime]
           [java.util AbstractMap$SimpleEntry ArrayDeque ArrayList Arrays Collection Comparator Date
                      Deque EnumMap EnumSet HashMap HashSet LinkedHashMap LinkedHashSet LinkedList
                      List Map Map$Entry Optional PriorityQueue Queue Random Set TreeMap TreeSet UUID]
           [java.util.concurrent Callable Executors TimeUnit]
           [java.util.regex Pattern]))

(defrecord RecEmpty [])
(defrecord RecSingle [a])
(defrecord RecA [a b])
(defrecord RecB [a b])

(definterface IValPair
  (getFirst [])
  (getSecond []))

(defrecord RecPair [x y]
  IValPair
  (getFirst [_] x)
  (getSecond [_] y))

(deftype CustomType [x y]
  IValPair
  (getFirst [_] x)
  (getSecond [_] y))

(deftype CustomTypeB [x y]
  IValPair
  (getFirst [_] x)
  (getSecond [_] y))

(deftype CustomEntry [k v]
  Map$Entry
  (getKey [_] k)
  (getValue [_] v)
  (setValue [_ _] (throw (UnsupportedOperationException.))))

(deftype CustomCloseable [v]
  Closeable
  (close [_]))

(deftype OnlyAutoCloseable [v]
  AutoCloseable
  (close [_]))

(deftype OnlyFlushable [v]
  Flushable
  (flush [_]))

(deftype ParentFirstCloseable [v]
  AutoCloseable
  (close [_])
  Closeable)

(deftype ParentFlushableCloseable [v]
  AutoCloseable
  (close [_])
  Flushable
  (flush [_])
  Closeable)

(defn- bytes=
  ([a b] (Arrays/equals ^bytes (eb/serialize a) ^bytes (eb/serialize b)))
  ([a b opts] (Arrays/equals ^bytes (eb/serialize a opts) ^bytes (eb/serialize b opts))))

(defn- all-equal?
  ([xs] (all-equal? xs nil))
  ([xs opts]
   (let [encoded (mapv #(eb/serialize % opts) xs)
         first-b (first encoded)]
     (every? #(Arrays/equals ^bytes first-b ^bytes %) (rest encoded)))))

(defn- all-distinct?
  ([xs] (all-distinct? xs nil))
  ([xs opts]
   (let [encoded (mapv #(vec (eb/serialize % opts)) xs)]
     (= (count encoded) (count (set encoded))))))

(deftest leaf-values-test
  (testing "equal leaf values serialize identically"
    (are [a b] (bytes= a b)
      nil nil
      true true
      false false
      \a \a
      \u03bb \u03bb
      "" ""
      "hello" "hello"
      "café 🚀" "café 🚀"
      :foo :foo
      :ns/foo :ns/foo
      'foo 'foo
      'ns/foo 'ns/foo))

  (testing "distinct leaf values and tricky boundaries do not collide"
    (let [s62-l1 (apply str (repeat 62 "a"))
          s63-l1 (apply str (repeat 63 "a"))
          s63-u16 (str (apply str (repeat 62 "a")) "λ")
          s64-l1 (apply str (repeat 64 "a"))
          s64-u16 (str (apply str (repeat 63 "a")) "λ")
          s5000-l1 (apply str (repeat 5000 "é"))
          s5000-u16-end (str (apply str (repeat 4999 "é")) "λ")
          s4097-hi-surrogate (str (.repeat "a" 4095) "\uD800a")
          s4097-lo-surrogate (str (.repeat "a" 4095) "\uDC00a")
          s4098-split-pair (str (.repeat "a" 4095) "🚀a")]
      (is (all-distinct?
            [nil false true 0 1 "" "\u0000" \u0000 \a "a" :a 'a
             :a/b (keyword nil "a/b") (keyword "" "a")
             (keyword "a/b" "c") (keyword "a" "b/c") "a/b"
             'a/b (symbol nil "a/b") (symbol "" "a")
             (symbol "a/b" "c") (symbol "a" "b/c")
             "\u00ff" "\u0100" "\uD800" "\uD801" "\uFFFD" "?"
             s62-l1 s63-l1 s63-u16 s64-l1 s64-u16 s5000-l1 s5000-u16-end
             s4097-hi-surrogate s4097-lo-surrogate s4098-split-pair
             (keyword nil "λ") (keyword "λ" "a") (keyword "a" "λ") (keyword "λ" "🚀")
             (symbol nil "λ") (symbol "λ" "a") (symbol "a" "λ")
             (keyword s63-l1 "k") (keyword s63-u16 "k") (keyword "ns" s63-l1) (keyword nil s63-l1)])))))

(deftest numbers-equivalence-test
  (testing "equivalent numeric values across types serialize identically"
    (are [group] (all-equal? group)
      [0 (byte 0) (short 0) (int 0) 0N BigInteger/ZERO 0.0 -0.0 (float 0.0) (float -0.0)
       0M 0.0M 0.000M (Ratio. BigInteger/ZERO BigInteger/ONE)
       (BigDecimal. BigInteger/ZERO Integer/MIN_VALUE)
       (BigDecimal. BigInteger/ZERO Integer/MAX_VALUE)
       (BigDecimal. "0E-1000000")
       (BigDecimal. "0E+1000000")]

      [1 (byte 1) (short 1) (int 1) 1N BigInteger/ONE 1.0 (float 1.0)
       1M 1.0M 1.000M (Ratio. (BigInteger/valueOf 2) (BigInteger/valueOf 2))]

      [-1 (byte -1) (short -1) (int -1) -1N (BigInteger/valueOf -1) -1.0 (float -1.0)
       -1M -1.00M (Ratio. (BigInteger/valueOf 3) (BigInteger/valueOf -3))]

      [127 (byte 127) (short 127) (int 127) 127N 127.0 127M]
      [128 (short 128) (int 128) 128N (BigInteger/valueOf 128) 128.0 128.00M]
      [-128 (byte -128) (short -128) (int -128) -128N (BigInteger/valueOf -128) -128.0 -128M]
      [-129 (short -129) (int -129) -129N (BigInteger/valueOf -129) -129.0 -129M]

      [Long/MAX_VALUE (bigint Long/MAX_VALUE) (BigInteger/valueOf Long/MAX_VALUE) (BigDecimal. Long/MAX_VALUE)]
      [Long/MIN_VALUE (bigint Long/MIN_VALUE) (BigInteger/valueOf Long/MIN_VALUE) (BigDecimal. Long/MIN_VALUE)]

      [9007199254740992 9007199254740992.0 9007199254740992N 9007199254740992M]
      [-9007199254740992 -9007199254740992.0 -9007199254740992N -9007199254740992M]

      [100000000000000000000000000000N
       (BigInteger. "100000000000000000000000000000")
       1E29M
       100000000000000000000000000000.00M]

      [0.5 (float 0.5) 1/2 0.5M 0.500M (Ratio. (BigInteger/valueOf 4) (BigInteger/valueOf 8))]
      [-0.25 (float -0.25) -1/4 -0.25M -0.250M]
      [0.1 0.1M 0.10M 1/10]
      [0.2 0.2M 0.200M 1/5]
      [19.99 19.99M 1999/100]
      [1e-7 1e-7M 1/10000000]
      [1e-30 1e-30M (/ 1N (.pow BigInteger/TEN 30))]
      [Double/MIN_VALUE 4.9E-324M]
      [(- Double/MIN_VALUE) -4.9E-324M]
      [(Double/longBitsToDouble 2) 9.9E-324M]
      [(- (Double/longBitsToDouble 2)) -9.9E-324M]
      [(Double/longBitsToDouble 3) 1.5E-323M]
      [Double/MIN_NORMAL 2.2250738585072014E-308M]
      [Double/MAX_VALUE 1.7976931348623157E+308M]
      [1e23 1E23M]
      [36028797018963968.0 3.602879701896397E16M]
      [-2.109808898695963E16 -2.109808898695963E16M]

      ;; Large-unscaled BigDecimal (scale 0, positive & negative, even, odd, and 5-divisible branches)
      [123456789012345678901234567891M 123456789012345678901234567891N]
      [123456789012345678901234567890.5M (+ 123456789012345678901234567890N 1/2)]
      [123456789012345678901234567890.2M (+ 123456789012345678901234567890N 1/5)]
      [123456789012345678901234567895.05M (/ 12345678901234567890123456789505N 100)]
      [-123456789012345678901234567890.5M (- -123456789012345678901234567890N 1/2)]
      [-123456789012345678901234567890.2M (- -123456789012345678901234567890N 1/5)]

      ;; Extreme BigDecimal positive/negative scales, 63-bit denominator overflow (scale < 28), & Long/MIN_VALUE
      [(Ratio. (BigInteger/valueOf 2) (.pow BigInteger/TEN 27)) (BigDecimal. "2E-27")]
      [(Ratio. (BigInteger/valueOf 5) (.pow BigInteger/TEN 27)) (BigDecimal. "5E-27")]
      [(Ratio. (BigInteger/valueOf 3) (.pow BigInteger/TEN 27)) (BigDecimal. "3E-27")]
      [(.pow BigInteger/TEN 500) (BigDecimal. "1E+500") (BigDecimal. BigInteger/ONE -500)]
      [(Ratio. BigInteger/ONE (.pow BigInteger/TEN 500)) (BigDecimal. "1E-500") (BigDecimal. BigInteger/ONE 500)]
      [(Ratio. (BigInteger/valueOf 2) (.pow BigInteger/TEN 500)) (BigDecimal. "2E-500")]
      [(Ratio. (BigInteger/valueOf 5) (.pow BigInteger/TEN 500)) (BigDecimal. "5E-500")]
      [(.multiply (BigInteger/valueOf Long/MIN_VALUE) BigInteger/TEN) (BigDecimal. (BigInteger/valueOf Long/MIN_VALUE) -1)]
      [(Ratio. (BigInteger/valueOf Long/MIN_VALUE) BigInteger/TEN) (BigDecimal. (BigInteger/valueOf Long/MIN_VALUE) 1)]
      [(Ratio. (BigInteger/valueOf Long/MIN_VALUE) (.pow BigInteger/TEN 100)) (BigDecimal. (BigInteger/valueOf Long/MIN_VALUE) 100)]
      [(.multiply (.shiftLeft BigInteger/ONE 100) (.pow BigInteger/TEN 500)) (BigDecimal. (.shiftLeft BigInteger/ONE 100) -500)]
      [(Ratio. (.shiftLeft BigInteger/ONE 100) (.pow BigInteger/TEN 500)) (BigDecimal. (.shiftLeft BigInteger/ONE 100) 500)]

      [##Inf Float/POSITIVE_INFINITY]
      [##-Inf Float/NEGATIVE_INFINITY]
      [##NaN Float/NaN (Double/longBitsToDouble 0x7ff8000000000001)]))

  (testing "distinct numeric values stay distinct"
    (is (all-distinct?
          [##-Inf Long/MIN_VALUE -129 -128 -1 -1/2 0 1/3 0.3333333333333333
           (float 0.1) (double 0.1) (+ 0.1 0.2) 0.3M 1 127 128
           9007199254740992 9007199254740993 Long/MAX_VALUE ##Inf ##NaN])))

  (testing "Schubfach double canonicalization across boundaries and random IEEE-754 doubles"
    (let [rng (Random. 2026)
          boundaries (concat
                       [0.1 0.2 0.3 (+ 0.1 0.2) 0.5 -0.5 0.25 0.125 0.0625 19.99 1e23
                        Double/MIN_VALUE (Double/longBitsToDouble 2) (Double/longBitsToDouble 3)
                        Double/MIN_NORMAL Double/MAX_VALUE
                        (Math/nextDown Double/MIN_NORMAL) (Math/nextUp Double/MIN_NORMAL)
                        (Math/nextDown 1.0) (Math/nextUp 1.0)
                        (Math/nextDown 1e23) (Math/nextUp 1e23)
                        9007199254740992.0 9007199254740994.0 36028797018963968.0
                        -2.109808898695963E16 (double (float 0.1)) (double Float/MIN_VALUE)]
                       (for [e (range -323 309)
                             :let [p (Double/parseDouble (str "1e" e))]
                             :when (and (Double/isFinite p) (not= p 0.0))
                             d [(Math/nextDown p) p (Math/nextUp p)]
                             :when (and (Double/isFinite d) (not= d 0.0))]
                         d)
                       (for [e (range -1074 1024)
                             :let [p (Math/scalb 1.0 e)]
                             d [(Math/nextDown p) p (Math/nextUp p)]
                             :when (and (Double/isFinite d) (not= d 0.0))]
                         d))
          randoms (loop [i 0 acc (transient [])]
                    (if (< i 50000)
                      (let [d (Double/longBitsToDouble (.nextLong rng))]
                        (recur (inc i)
                               (if (and (Double/isFinite d) (not= d 0.0))
                                 (conj! acc d)
                                 acc)))
                      (persistent! acc)))
          samples (distinct (concat boundaries randoms))
          seen (HashSet. (count samples))]
      (is (every? #(.add seen (ByteBuffer/wrap (eb/serialize %))) samples)
          "Distinct finite doubles must serialize to distinct byte sequences")
      ;; OpenJDK adopted Schubfach (JDK-4511638) in JDK 19; cross-check against BigDecimal/valueOf on JDK 19+
      (when (>= (.feature (Runtime/version)) 19)
        (let [mismatches (filterv (fn [^double d]
                                    (not (bytes= d (BigDecimal/valueOf d))))
                                  samples)]
          (is (empty? mismatches) (str "First mismatches: " (take 5 mismatches))))))))

(deftest numbers-policy-test
  (let [val-opts (eb/options {:numbers :value})
        clj-opts (eb/options {:numbers :clojure})
        strict-opts (eb/options {:numbers :strict})
        custom-enc {CustomType (fn [^CustomType c] [(.-x c) (.-y c)])}]
    (testing ":numbers :value matches default behavior"
      (is (identical? (eb/options nil) val-opts))
      (is (identical? (eb/options nil) (eb/options {:numbers nil})))
      (is (all-equal? [1 (int 1) 1N 1.0 (float 1.0) 1M 1.00M] val-opts)))

    (testing ":numbers :clojure matches Clojure = categories"
      (are [group] (all-equal? group clj-opts)
        [0 (byte 0) (short 0) (int 0) 0N BigInteger/ZERO]
        [1 (byte 1) (short 1) (int 1) 1N BigInteger/ONE]
        [-1 (byte -1) (short -1) (int -1) -1N (BigInteger/valueOf -1)]
        [Long/MAX_VALUE (bigint Long/MAX_VALUE) (BigInteger/valueOf Long/MAX_VALUE)]
        [Long/MIN_VALUE (bigint Long/MIN_VALUE) (BigInteger/valueOf Long/MIN_VALUE)]
        [100000000000000000000000000000N (BigInteger. "100000000000000000000000000000")]

        [0.0 -0.0 (float 0.0) (float -0.0)]
        [1.0 (float 1.0)]
        [0.5 (float 0.5)]
        [##Inf Float/POSITIVE_INFINITY]
        [##-Inf Float/NEGATIVE_INFINITY]
        [##NaN Float/NaN (Double/longBitsToDouble 0x7ff8000000000001) (Float/intBitsToFloat 0x7fc00001)]

        [0M 0.0M 0.000M (BigDecimal. "-0.0")
         (BigDecimal. BigInteger/ZERO Integer/MIN_VALUE)
         (BigDecimal. BigInteger/ZERO Integer/MAX_VALUE)
         (BigDecimal. "0E+1000000")]
        [1M 1.0M 1.000M (BigDecimal. "1E0") (BigDecimal. "10E-1")]
        [0.5M 0.500M]
        [1E29M 100000000000000000000000000000M 100000000000000000000000000000.00M]
        [(BigDecimal. "1E+500000") (BigDecimal. "10E+499999")]
        ;; Fast path and BigInteger scale-underflow fallback agree at Integer/MIN_VALUE
        [(BigDecimal. BigInteger/TEN Integer/MIN_VALUE)
         (BigDecimal. (BigInteger/valueOf 100) (inc Integer/MIN_VALUE))
         (BigDecimal. (.pow BigInteger/TEN 20) (+ Integer/MIN_VALUE 19))]
        [(BigDecimal. (.pow BigInteger/TEN 100) Integer/MIN_VALUE)
         (BigDecimal. (.pow BigInteger/TEN 101) (inc Integer/MIN_VALUE))]

        [1/2 (Ratio. (BigInteger/valueOf 2) (BigInteger/valueOf 4))
         (Ratio. (BigInteger/valueOf -1) (BigInteger/valueOf -2))]
        [(Ratio. BigInteger/ZERO BigInteger/ONE) (Ratio. BigInteger/ZERO (BigInteger/valueOf 5))]
        [(Ratio. BigInteger/ONE BigInteger/ONE)
         (Ratio. (BigInteger/valueOf 2) (BigInteger/valueOf 2))
         (Ratio. (BigInteger/valueOf -3) (BigInteger/valueOf -3))])

      (are [group] (all-distinct? group clj-opts)
        [0 0.0 0M (Ratio. BigInteger/ZERO BigInteger/ONE)]
        [1 1.0 1M (Ratio. BigInteger/ONE BigInteger/ONE)]
        [0.5 0.5M 1/2]
        [0.1 0.1M 1/10 (float 0.1)]
        [1/3 0.3333333333333333]
        [##-Inf ##Inf ##NaN]
        [(BigDecimal. "1E+500000") (BigDecimal. "1E+500001")])

      ;; :max-bigdecimal-scale is accepted without effect under :clojure
      (is (bytes= (BigDecimal. "1E+500000") (BigDecimal. "10E+499999")
                  {:numbers :clojure :max-bigdecimal-scale 0}))
      (is (thrown? IllegalArgumentException
                   (eb/serialize (Ratio. BigInteger/ONE BigInteger/ZERO) clj-opts))))

    (testing ":numbers :strict separates concrete JVM numeric types and BigDecimal scale"
      (are [group] (all-equal? group strict-opts)
        [1N (clojure.lang.BigInt/fromBigInteger BigInteger/ONE)]
        [100000000000000000000000000000N
         (clojure.lang.BigInt/fromBigInteger (BigInteger. "100000000000000000000000000000"))]
        [##NaN (Double/longBitsToDouble 0x7ff8000000000001)]
        [Float/NaN (Float/intBitsToFloat 0x7fc00001)]
        [0.0M (BigDecimal. "-0.0")])

      (are [group] (all-distinct? group strict-opts)
        [(byte 1) (short 1) (int 1) 1 1N BigInteger/ONE
         (float 1.0) 1.0 1M 1.0M 1.00M
         (Ratio. BigInteger/ONE BigInteger/ONE)
         (Ratio. (BigInteger/valueOf 2) (BigInteger/valueOf 2))]
        [(byte 0) (short 0) (int 0) 0 0N BigInteger/ZERO
         (float 0.0) (float -0.0) 0.0 -0.0
         0M 0.0M 0.00M
         (Ratio. BigInteger/ZERO BigInteger/ONE)
         (Ratio. BigInteger/ZERO (BigInteger/valueOf 5))]
        [1/2
         (Ratio. (BigInteger/valueOf 2) (BigInteger/valueOf 4))
         (Ratio. (BigInteger/valueOf -1) (BigInteger/valueOf -2))]
        [Float/NaN Double/NaN
         Float/POSITIVE_INFINITY Double/POSITIVE_INFINITY
         Float/NEGATIVE_INFINITY Double/NEGATIVE_INFINITY])

      ;; :max-bigdecimal-scale is accepted without effect under :strict
      (is (not (bytes= (BigDecimal. BigInteger/ONE Integer/MIN_VALUE)
                       (BigDecimal. BigInteger/ONE Integer/MAX_VALUE)
                       {:numbers :strict :max-bigdecimal-scale 0})))
      (is (thrown? IllegalArgumentException
                   (eb/serialize (Ratio. BigInteger/ONE BigInteger/ZERO) strict-opts))))

    (testing "collections, metadata, custom encoders, and write-to respect :numbers policy"
      (is (= {:value-int-long true
              :value-int-double true
              :clojure-int-long true
              :clojure-int-double false
              :strict-int-long false
              :strict-int-double false
              :meta-clojure-eq true
              :meta-clojure-neq false
              :meta-strict-neq false
              :custom-clojure-eq true
              :custom-clojure-neq false
              :custom-strict-neq false}
             {:value-int-long (bytes= {:a 1} {:a (int 1)} val-opts)
              :value-int-double (bytes= {:a 1} {:a 1.0} val-opts)
              :clojure-int-long (bytes= {:a 1} {:a (int 1)} clj-opts)
              :clojure-int-double (bytes= {:a 1} {:a 1.0} clj-opts)
              :strict-int-long (bytes= {:a 1} {:a (int 1)} strict-opts)
              :strict-int-double (bytes= {:a 1} {:a 1.0} strict-opts)
              :meta-clojure-eq (bytes= (with-meta [1] {:v 1}) (with-meta [1] {:v (int 1)})
                                       {:numbers :clojure :include-meta? true})
              :meta-clojure-neq (bytes= (with-meta [1] {:v 1}) (with-meta [1] {:v 1.0})
                                        {:numbers :clojure :include-meta? true})
              :meta-strict-neq (bytes= (with-meta [1] {:v 1}) (with-meta [1] {:v (int 1)})
                                       {:numbers :strict :include-meta? true})
              :custom-clojure-eq (bytes= (->CustomType 1 2) (->CustomType (int 1) 2N)
                                         {:numbers :clojure :encoders custom-enc})
              :custom-clojure-neq (bytes= (->CustomType 1 2) (->CustomType 1.0 2)
                                          {:numbers :clojure :encoders custom-enc})
              :custom-strict-neq (bytes= (->CustomType 1 2) (->CustomType (int 1) 2)
                                         {:numbers :strict :encoders custom-enc})}))

      ;; Mixed-number maps and sets serialize deterministically regardless of insertion order
      (are [opts] (and (bytes= {1 :a 1.0 :b} (array-map 1.0 :b 1 :a) opts)
                       (bytes= #{1 1.0 1M} (hash-set 1M 1.0 1) opts))
        val-opts
        clj-opts
        strict-opts)

      ;; write-to matches serialize across policies
      (let [sample {:i (int 1) :l 1 :f (float 1.0) :d 1.0 :m 1.00M :r 1/2}]
        (are [opts] (let [expected (eb/serialize sample opts)
                          baos (ByteArrayOutputStream.)]
                      (eb/write-to baos sample opts)
                      (Arrays/equals expected (.toByteArray baos)))
          val-opts
          clj-opts
          strict-opts)))

    (testing "primitive arrays are unchanged across :numbers policies"
      (let [fa1 (float-array [0.0 Float/NaN 1.5])
            fa2 (float-array [(float -0.0) (Float/intBitsToFloat 0x7fc00001) 1.5])
            da1 (double-array [0.0 Double/NaN 1.5])
            da2 (double-array [-0.0 (Double/longBitsToDouble 0x7ff8000000000001) 1.5])]
        (are [opts] (and (bytes= fa1 fa2 opts) (bytes= da1 da2 opts))
          val-opts
          clj-opts
          strict-opts)
        (is (every? #(Arrays/equals (eb/serialize fa1 val-opts) (eb/serialize fa1 %))
                    [clj-opts strict-opts]))
        (is (every? #(Arrays/equals (eb/serialize da1 val-opts) (eb/serialize da1 %))
                    [clj-opts strict-opts]))))))

(deftest sequential-collections-test
  (testing "equal sequential collections serialize identically"
    (are [group] (all-equal? group)
      [[] '() (lazy-seq []) PersistentQueue/EMPTY (ArrayList.) (LinkedList.)
       (List/of) (vector-of :int) (vector-of :double)]

      [[1 2 3]
       '(1 2 3)
       (range 1 4)
       (lazy-seq [1 2 3])
       (cons 1 [2 3])
       (concat [1] [2 3])
       (map inc [0 1 2])
       (take 3 (iterate inc 1))
       (vector-of :long 1 2 3)
       (seq (int-array [1 2 3]))
       (into PersistentQueue/EMPTY [1 2 3])
       (ArrayList. [1 2 3])
       (LinkedList. [1 2 3])
       (List/of 1 2 3)
       (List/of (int 1) (short 2) 3N)
       (subvec [0 1 2 3 4] 1 4)
       (eduction (map inc) [0 1 2])
       (rseq [3 2 1])
       (ArrayList. ^Collection (vec [(int 1) (short 2) 3N]))
       (vector-of :byte 1 2 3)
       (vector-of :short 1 2 3)
       (vector-of :int 1 2 3)
       (vector-of :long 1 2 3)
       (vector-of :float 1 2 3)
       (vector-of :double 1 2 3)
       (seq (byte-array [1 2 3]))
       (seq (short-array [1 2 3]))
       (seq (int-array [1 2 3]))
       (seq (long-array [1 2 3]))
       (seq (float-array [1 2 3]))
       (seq (double-array [1 2 3]))
       (seq (object-array [1 2 3]))]

      [[true false]
       (vector-of :boolean true false)
       (seq (boolean-array [true false]))
       (List/of true false)]

      [[0 0 1/2 0.1M]
       (vector-of :double 0.0 -0.0 0.5 0.1)
       (seq (double-array [0.0 -0.0 0.5 0.1]))]

      [[0 0 1/2]
       (vector-of :float 0.0 -0.0 0.5)
       (seq (float-array [0.0 -0.0 0.5]))]

      [(first {:a 1})
       [:a 1]
       '(:a 1)
       (Map/entry :a 1)
       (AbstractMap$SimpleEntry. :a 1)
       (first (doto (HashMap.) (.put :a 1)))
       (->CustomEntry :a 1)]
      [(seq {:a 1}) (seq (doto (HashMap.) (.put :a 1))) [[:a 1]]]
      [(repeat 3 :x) (take 3 (repeat :x)) [:x :x :x] '(:x :x :x)]
      [(take 3 (cycle [1 2])) [1 2 1]]
      [(cons 1 (repeat 2 :x)) (concat [1] (repeat 2 :x)) [1 :x :x]]
      [(cycle []) [] '()]
      [(seq "abc") [\a \b \c] '(\a \b \c) (vector-of :char \a \b \c) (seq (char-array [\a \b \c]))])))

(defn- custom-any-comparator
  "A comparator that accepts nil and mixed types (ordered by class name then str)."
  ^Comparator []
  (reify Comparator
    (compare [_ a b]
      (cond
        (= a b) 0
        (nil? a) -1
        (nil? b) 1
        :else (let [c (compare (.getName (class a)) (.getName (class b)))]
                (if (zero? c)
                  (compare (pr-str a) (pr-str b))
                  c))))))

(deftest sets-canonicalization-test
  (testing "sets are independent of order, implementation, and comparator"
    (let [rev (reify Comparator (compare [_ a b] (compare b a)))]
      (are [group] (all-equal? group)
        [#{} (hash-set) (sorted-set) (HashSet.) (LinkedHashSet.) (TreeSet.) (Set/of)]
        [#{:x} (sorted-set :x) (HashSet. [:x]) (TreeSet. [:x]) (Set/of :x)]
        [#{DayOfWeek/MONDAY DayOfWeek/FRIDAY} (EnumSet/of DayOfWeek/MONDAY DayOfWeek/FRIDAY)]

        [#{:a :b :c}
         (hash-set :c :a :b)
         (sorted-set :c :b :a)
         (sorted-set-by rev :a :b :c)
         (HashSet. [:b :c :a])
         (LinkedHashSet. [:c :a :b])
         (TreeSet. [:b :a :c])
         (doto (TreeSet. rev) (.add :a) (.add :b) (.add :c))
         (Set/of :c :a :b)]

        ;; Large set (> 16 elements to exercise mergeSort path, including pre-sorted early exit)
        [(set (range 50))
         (set (reverse (range 50)))
         (into (sorted-set-by rev) (range 50))
         (LinkedHashSet. ^Collection (vec (shuffle (range 50))))
         (LinkedHashSet. ^Collection (vec (range 50)))
         (Set/of ^objects (object-array (range 50)))]

        ;; Pre-sorted >16 string set (already sorted in canonical byte order for mergeSort fast path)
        [(set (map #(format "%02d" %) (range 24)))
         (LinkedHashSet. ^Collection (mapv #(format "%02d" %) (range 24)))]

        ;; Sets with ==-equivalent values in different orders
        [#{1 1.0} #{1.0 1} (LinkedHashSet. [1 1.0]) (LinkedHashSet. [1.0 1])])))

  (testing "sets containing nil, non-Comparable values, and heterogeneous types"
    (let [cmp (custom-any-comparator)
          items [nil 1 :a "b" {:x 1 :y 2} #{:p :q} [4 5]]
          rev-items (reverse items)]
      (is (all-equal?
            [(set items)
             (set rev-items)
             (LinkedHashSet. items)
             (LinkedHashSet. ^Collection rev-items)
             (into (sorted-set-by cmp) items)
             (doto (TreeSet. cmp) (.addAll rev-items))]))))

  (testing "sorted sets follow value-based canonical equivalence where Clojure = is lossy or comparator-dependent"
    (are [a b] (and (= a b) (not (bytes= a b)))
      (sorted-set 1/3) (sorted-set 0.3333333333333333)
      (sorted-set-by String/CASE_INSENSITIVE_ORDER "a") (sorted-set-by String/CASE_INSENSITIVE_ORDER "A"))))

(deftest maps-canonicalization-test
  (testing "maps are independent of order, implementation, and comparator"
    (let [rev (reify Comparator (compare [_ a b] (compare b a)))
          large-entries (mapv (fn [i] [(keyword (str "k" i)) i]) (range 40))]
      (are [group] (all-equal? group)
        [{} (hash-map) (array-map) (sorted-map) (HashMap.) (LinkedHashMap.) (TreeMap.) (Map/of)]
        [{:a 1} (sorted-map :a 1) (doto (HashMap.) (.put :a 1)) (doto (TreeMap.) (.put :a 1)) (Map/of :a 1)]
        [{DayOfWeek/MONDAY 1 DayOfWeek/FRIDAY 5}
         (doto (EnumMap. DayOfWeek) (.put DayOfWeek/FRIDAY 5) (.put DayOfWeek/MONDAY 1))]
        (let [m (bean (Date. 0))] [m (into {} m)])

        [{:a 1 :b 2 :c 3}
         (array-map :c 3 :a 1 :b 2)
         (hash-map :b 2 :c 3 :a 1)
         (struct (create-struct :a :b :c) 1 2 3)
         (sorted-map :c 3 :b 2 :a 1)
         (sorted-map-by rev :a 1 :b 2 :c 3)
         (doto (HashMap.) (.put :b 2) (.put :c 3) (.put :a 1))
         (doto (LinkedHashMap.) (.put :c 3) (.put :a 1) (.put :b 2))
         (doto (TreeMap.) (.put :b 2) (.put :a 1) (.put :c 3))
         (doto (TreeMap. rev) (.put :a 1) (.put :b 2) (.put :c 3))
         (Map/of :c 3 :a 1 :b 2)]

        ;; Large map (> 16 entries to exercise mergeSort path)
        [(into {} large-entries)
         (into {} (reverse large-entries))
         (into (sorted-map-by rev) large-entries)
         (reduce (fn [^LinkedHashMap m [k v]] (.put m k v) m)
                 (LinkedHashMap.)
                 (shuffle large-entries))
         (Map/ofEntries (into-array Map$Entry (map (fn [[k v]] (Map/entry k v)) (shuffle large-entries))))]

        ;; Pre-sorted >16 string-keyed map (already sorted in canonical byte order for mergeSortMap fast path)
        [(into {} (map (fn [i] [(format "%02d" i) i]) (range 24)))
         (reduce (fn [^LinkedHashMap m i] (.put m (format "%02d" i) i) m)
                 (LinkedHashMap.)
                 (range 24))]

        ;; Tie-breaking when non-= keys collapse under == (e.g. 1 and 1.0)
        [{1 :a, 1.0 :b}
         {1.0 :b, 1 :a}
         (doto (LinkedHashMap.) (.put 1 :a) (.put 1.0 :b))
         (doto (LinkedHashMap.) (.put 1.0 :b) (.put 1 :a))])))

  (testing "maps with nil keys/values, heterogeneous keys, and custom comparators"
    (let [cmp (custom-any-comparator)
          pairs [[nil :nil-val]
                 [1 nil]
                 [:k "v"]
                 [{:nested 1} #{1 2}]
                 [[1 2] {:a 10 :b 20}]]]
      (is (all-equal?
            [(into {} pairs)
             (into {} (reverse pairs))
             (reduce (fn [^LinkedHashMap m [k v]] (.put m k v) m) (LinkedHashMap.) pairs)
             (reduce (fn [^LinkedHashMap m [k v]] (.put m k v) m) (LinkedHashMap.) (reverse pairs))
             (into (sorted-map-by cmp) pairs)
             (reduce (fn [^TreeMap m [k v]] (.put m k v) m) (TreeMap. cmp) (reverse pairs))]))))

  (testing "deeply nested unordered collections (> 8 nesting depths, exercising SortFrame growth and trim)"
    (let [m1 {:a #{{:b1 {1 #{{:c {:d 1 :e 2}} {:c {:d 3 :e 4}}}
                         2 {:z 9 :y 8}}}
                   {:b2 {2 {:y 8 :z 9}
                         1 #{{:c {:e 4 :d 3}} {:c {:e 2 :d 1}}}}}}
              :x [#{3 2 1} {:p 1 :q 2}]}
          m2 {:x [#{1 3 2} {:q 2 :p 1}]
              :a #{{:b2 {1 #{{:c {:e 2 :d 1}} {:c {:e 4 :d 3}}}
                         2 {:z 9 :y 8}}}
                   {:b1 {2 {:y 8 :z 9}
                         1 #{{:c {:e 4 :d 3}} {:c {:d 1 :e 2}}}}}}}
          nest (fn [flip?]
                 (reduce (fn [acc i]
                           (if flip?
                             (array-map :v acc :k i)
                             (array-map :k i :v acc)))
                         {:leaf 1 :end 2}
                         (range 12)))]
      (is (= m1 m2))
      (is (bytes= m1 m2))
      (is (bytes= (nest false) (nest true)))))

  (testing "sorted maps follow value-based canonical equivalence where Clojure = is lossy or comparator-dependent"
    (are [a b] (and (= a b) (not (bytes= a b)))
      (sorted-map 1/3 :v) (sorted-map 0.3333333333333333 :v)
      (sorted-map-by String/CASE_INSENSITIVE_ORDER "a" 1) (sorted-map-by String/CASE_INSENSITIVE_ORDER "A" 1))))

(deftest records-test
  (testing "equal records serialize identically regardless of extra-key order"
    (are [group] (all-equal? group)
      [(->RecEmpty) (map->RecEmpty {})]
      [(assoc (->RecEmpty) :a 1) (map->RecEmpty {:a 1.0})]
      [(->RecSingle 1) (map->RecSingle {:a 1.0})]
      [(assoc (->RecSingle 1) :b 2 :c 3) (assoc (->RecSingle 1) :c 3 :b 2)]
      [(->RecA 1 2) (map->RecA {:b 2 :a 1}) (->RecA 1.0 2N)]
      [(assoc (->RecA 1 2) :c 3 :d 4) (assoc (->RecA 1 2) :d 4 :c 3)]
      [(->RecA nil nil) (map->RecA {:a nil :b nil})]))

  (testing "records are distinct from plain maps and other record classes"
    (is (all-distinct? [(->RecEmpty) {} (->RecSingle 1) {:a 1} (->RecA 1 2) (->RecB 1 2) {:a 1 :b 2}]))))

(deftest uuid-and-date-time-test
  (testing "UUIDs serialize canonically"
    (let [u1 (UUID/fromString "550e8400-e29b-41d4-a716-446655440000")
          u2 (UUID. (unchecked-long 0x550e8400e29b41d4) (unchecked-long 0xa716446655440000))
          u3 (UUID/fromString "550e8400-e29b-41d4-a716-446655440001")]
      (is (bytes= u1 u2))
      (is (all-distinct? [u1 u3 (str u1)]))))

  (testing "legacy Date / sql.Timestamp / sql.Date / sql.Time share one canonical universe"
    (are [group] (all-equal? group)
      [(Date. 1000) (Timestamp. 1000) (java.sql.Date. 1000) (java.sql.Time. 1000)]
      [(Date. 0) (Timestamp. 0)]
      [(Date. -1) (Timestamp. -1)]
      [(Date. -1500) (Timestamp. -1500)]
      [(Date. Long/MIN_VALUE) (Timestamp. Long/MIN_VALUE)]
      [(Date. (inc Long/MIN_VALUE)) (Timestamp. (inc Long/MIN_VALUE))]
      [(Date. Long/MAX_VALUE) (Timestamp. Long/MAX_VALUE)])

    (is (all-distinct?
          [(Date. 1000)
           (doto (Timestamp. 1000) (.setNanos 123456))
           (doto (Timestamp. 1000) (.setNanos 123457))
           (Date. Long/MIN_VALUE)
           (doto (Timestamp. Long/MIN_VALUE) (.setNanos 192000001))
           (Date. Long/MAX_VALUE)
           (doto (Timestamp. Long/MAX_VALUE) (.setNanos 0))
           (Instant/ofEpochMilli 1000)]))

    ;; Overflow-corrupted or inconsistent sql.Timestamp values must fail rather than collide
    (are [ts] (thrown? IllegalArgumentException (eb/serialize ts))
      (doto (Timestamp. Long/MIN_VALUE) (.setNanos 0))
      (doto (Timestamp. Long/MIN_VALUE) (.setNanos 191999999))
      (doto (Timestamp. Long/MAX_VALUE) (.setNanos 999999999))
      (doto (Timestamp. Long/MAX_VALUE) (.setNanos 808000000))
      (proxy [Timestamp] [0] (getNanos [] -1))
      (proxy [Timestamp] [0] (getNanos [] 1000000000))))

  (testing "java.time value types match their .equals contracts"
    (are [group] (all-equal? group)
      [(Instant/ofEpochSecond 1 0) (Instant/ofEpochMilli 1000)]
      [(LocalDate/of 2026 12 11) (LocalDate/parse "2026-12-11")]
      [(LocalTime/of 9 30 15 123) (LocalTime/parse "09:30:15.000000123")]
      [(LocalDateTime/of 2026 12 11 9 30) (LocalDateTime/parse "2026-12-11T09:30:00")]
      [(OffsetDateTime/parse "2026-01-01T00:00:00Z")
       (OffsetDateTime/of 2026 1 1 0 0 0 0 ZoneOffset/UTC)]
      [(OffsetTime/parse "09:30:00+02:00")
       (OffsetTime/of 9 30 0 0 (ZoneOffset/ofHours 2))]
      [(ZonedDateTime/parse "2026-01-01T00:00:00Z[UTC]")
       (ZonedDateTime/of 2026 1 1 0 0 0 0 (ZoneId/of "UTC"))]
      [(ZoneId/of "Z") ZoneOffset/UTC (ZoneOffset/of "+00:00")]
      [(Duration/ofSeconds 1 500000000) (Duration/ofMillis 1500)]
      [(Period/of 1 2 3) (Period/parse "P1Y2M3D")]
      [(Year/of 2026) (Year/parse "2026")]
      [(YearMonth/of 2026 12) (YearMonth/parse "2026-12")]
      [(MonthDay/of 12 11) (MonthDay/parse "--12-11")])

    (is (all-distinct?
          [(Date. 0)
           (Instant/ofEpochSecond 0)
           (LocalDate/of 2026 1 1)
           (LocalTime/of 0 0)
           (LocalDateTime/of 2026 1 1 0 0)
           (OffsetDateTime/parse "2026-01-01T00:00:00Z")
           (OffsetDateTime/parse "2026-01-01T01:00:00+01:00")
           (OffsetTime/parse "00:00:00Z")
           (OffsetTime/parse "01:00:00+01:00")
           (ZonedDateTime/parse "2026-01-01T00:00:00Z[UTC]")
           (ZonedDateTime/parse "2026-01-01T00:00:00Z[Z]")
           (ZonedDateTime/parse "2026-01-01T00:00:00Z[Europe/London]")
           (ZoneId/of "UTC")
           ZoneOffset/UTC
           (Duration/ofSeconds 1)
           (Period/ofDays 1)
           (Year/of 2026)
           (YearMonth/of 2026 1)
           (MonthDay/of 1 1)]))))

(deftest enum-pattern-uri-class-var-edn-test
  (testing "Enums (including constants with anonymous subclasses like TimeUnit)"
    (are [a b] (bytes= a b)
      DayOfWeek/MONDAY DayOfWeek/MONDAY
      TimeUnit/SECONDS TimeUnit/SECONDS)
    (is (all-distinct? [DayOfWeek/MONDAY DayOfWeek/TUESDAY TimeUnit/SECONDS TimeUnit/MILLISECONDS
                        "MONDAY" :MONDAY])))

  (testing "Regex Patterns"
    (are [a b] (bytes= a b)
      #"abc" #"abc"
      #"abc" (Pattern/compile "abc")
      (Pattern/compile "abc" Pattern/CASE_INSENSITIVE)
      (Pattern/compile "abc" Pattern/CASE_INSENSITIVE))
    (is (all-distinct? [#"abc" #"(?i)abc" (Pattern/compile "abc" Pattern/CASE_INSENSITIVE) "abc"])))

  (testing "URIs canonicalize to match java.net.URI.equals"
    (are [a b] (and (= a b) (bytes= a b))
      (URI. "HTTP://EXAMPLE.COM/Foo%2fbar?q=a%3db#Frag%2a")
      (URI. "http://example.com/Foo%2Fbar?q=a%3Db#Frag%2A")

      (URI. "http://[2001:DB8::1]/a")
      (URI. "http://[2001:db8::1]/a")

      (URI. "MAILTO:User@Example.COM")
      (URI. "mailto:User@Example.COM")

      (URI. "/a/b%2fc")
      (URI. "/a/b%2Fc")

      (URI. "FOO://my_reg%2fa/x")
      (URI. "foo://my_reg%2Fa/x")

      (URI. "http://example.com/a%20b/%a0%bF%cD%AF%09%9a")
      (URI. "http://example.com/a%20b/%A0%BF%CD%AF%09%9A")

      (URI. "file:///tmp")
      (URI. "file:/tmp"))

    (is (all-distinct?
          [(URI. "http://example.com/Foo")
           (URI. "http://example.com/foo")
           (URI. "http://example.com")
           (URI. "http://example.com/")
           (URI. "http://example.com:80")
           (URI. "http://example.com/a%2Fb")
           (URI. "http://example.com/a/b")
           (URI. "file:/tmp")
           "http://example.com"])))

  (testing "Class, Var, TaggedLiteral, and ReaderConditional"
    (are [a b] (bytes= a b)
      String String
      Long/TYPE Long/TYPE
      #'clojure.core/inc #'clojure.core/inc
      (tagged-literal 'my/tag {:a 1 :b 2}) (tagged-literal 'my/tag {:b 2 :a 1})
      (reader-conditional '(:clj 1 :cljs 2) false) (reader-conditional [:clj 1 :cljs 2] false))

    (is (all-distinct?
          [String Long Long/TYPE (class (byte-array 0)) "java.lang.String"
           #'clojure.core/inc #'clojure.core/dec 'clojure.core/inc :clojure.core/inc
           (tagged-literal 'my/tag {:a 1}) (tagged-literal 'other/tag {:a 1}) ['my/tag {:a 1}]
           (reader-conditional '(:clj 1) false) (reader-conditional '(:clj 1) true) '(:clj 1)])))

  (testing "Vars preserve both parts of the namespace symbol and reject unmapped or removed-ns Vars"
    (let [suffix (str (gensym "equibytes-var-test-"))
          names [(symbol "a" suffix) (symbol "x" suffix) (symbol suffix)
                 (symbol nil (str "a/" suffix))]
          stale-ns-sym (gensym "equibytes-stale-var-ns-")]
      (try
        (is (all-distinct? (mapv #(intern (create-ns %) 'k) names)))
        (let [ns1 (create-ns stale-ns-sym)
              v1 (intern ns1 'x 1)]
          (ns-unmap ns1 'x)
          (is (thrown? IllegalArgumentException (eb/serialize v1)))
          (let [v2 (intern ns1 'x 2)]
            (is (bytes= v2 v2))
            (is (thrown? IllegalArgumentException (eb/serialize v1)))
            (remove-ns stale-ns-sym)
            (is (thrown? IllegalArgumentException (eb/serialize v2)))
            (let [ns2 (create-ns stale-ns-sym)
                  v3 (intern ns2 'x 3)]
              (is (bytes= v3 v3))
              (is (thrown? IllegalArgumentException (eb/serialize v2))))))
        (finally
          (run! remove-ns (conj names stale-ns-sym)))))))

(deftest arrays-test
  (testing "all Java array types serialize canonically by content"
    (are [a b] (bytes= a b)
      (byte-array [1 2 3]) (byte-array [1 2 3])
      (boolean-array [true false]) (boolean-array [true false])
      (short-array [1 2 3]) (short-array [1 2 3])
      (char-array [\a \b]) (char-array [\a \b])
      (int-array [1 2 3]) (int-array [1 2 3])
      (long-array [1 2 3]) (long-array [1 2 3])
      (float-array [0.0 Float/NaN 1.5])
      (float-array [(float -0.0) (Float/intBitsToFloat 0x7fc00001) 1.5])
      (double-array [0.0 ##NaN 1.5])
      (double-array [-0.0 (Double/longBitsToDouble 0x7ff8000000000001) 1.5])
      (object-array [{:a 1 :b 2} 0.1M]) (object-array [{:b 2 :a 1} 1/10])
      (into-array String ["a" "b"]) (into-array String ["a" "b"])
      (into-array [(int-array [1 2]) (int-array [3 4])])
      (into-array [(int-array [1 2]) (int-array [3 4])])))

  (testing "arrays of different component types and Clojure vectors do not collide"
    (is (all-distinct?
          [(byte-array [1 2]) (short-array [1 2]) (int-array [1 2]) (long-array [1 2])
           (float-array [1 2]) (double-array [1 2]) (object-array [1 2])
           (into-array Number [1 2]) [1 2]]))

    (is (all-distinct?
          [(byte-array 0) (boolean-array 0) (short-array 0) (char-array 0)
           (int-array 0) (long-array 0) (float-array 0) (double-array 0)
           (object-array 0) (make-array String 0) []]))))

(deftest metadata-test
  (testing "metadata is ignored by default"
    (are [a b] (bytes= a b)
      (with-meta [1 2] {:a 1}) [1 2]
      (with-meta (vector-of :int 1 2) {:a 1}) [1 2]
      (with-meta {:x 1} {:m 1}) {:x 1}
      (with-meta #{1 2} {:m 1}) #{2 1}
      (with-meta 'sym {:tag 'String}) 'sym
      (with-meta (->RecA 1 2) {:m 1}) (->RecA 1 2)))

  (testing "metadata is included and canonicalized when :include-meta? is true"
    (let [opts (eb/options {:include-meta? true})]
      (are [group] (all-equal? group opts)
        [(with-meta [1 2] {:a 1 :b 2})
         (with-meta '(1 2) {:b 2 :a 1})
         (with-meta (vector-of :int 1 2) {:b 2 :a 1})]
        [(with-meta [1 2] nil) [1 2]]
        [(with-meta [1 (with-meta [2] {:k 1 :j 2})] {:outer true})
         (with-meta (list 1 (with-meta '(2) {:j 2 :k 1})) {:outer true})])

      (is (all-distinct?
            [[1 2]
             (with-meta [1 2] {})
             (with-meta [1 2] {:a 1})
             (with-meta [1 2] {:a 2})
             [{:a 1} [1 2]]
             (with-meta [1 2] (with-meta {:a 1} {:meta-of-meta true}))]
            opts))

      ;; Interned Vars carry :ns Namespace metadata; :include-meta? must ignore IReference Var metadata
      (is (bytes= #'clojure.core/inc #'clojure.core/inc opts))
      (is (bytes= [#'clojure.core/inc] [#'clojure.core/inc] opts))
      ;; Unsupported IMeta values still fail cleanly on their own type (not on their metadata)
      (is (thrown-with-msg? IllegalArgumentException #"clojure\.lang\.Atom"
            (eb/serialize (atom 1 :meta {:ns *ns*}) opts)))))

  (testing ":include-meta? follows Clojure truthiness in both options forms"
    (let [v (with-meta [1 2] {:m 1})]
      (are [flag expected] (let [raw {:include-meta? flag}]
                             (apply = (map #(vec (eb/serialize v %))
                                           [raw (eb/options raw) {:include-meta? expected}])))
        nil false
        false false
        "false" true))))

(deftest custom-encoders-test
  (testing "ad-hoc :encoders map and compiled eb/options produce identical results"
    (let [raw-opts {:encoders {CustomType (fn [^CustomType c] [(.-x c) (.-y c)])
                               CustomTypeB (fn [^CustomTypeB c] [(.-x c) (.-y c)])}}
          compiled-opts (eb/options raw-opts)
          c1 (->CustomType 1 {:a 1 :b 2})
          c2 (->CustomType 1.0 {:b 2 :a 1})
          cb (->CustomTypeB 1 {:a 1 :b 2})]
      (is (and (Arrays/equals (eb/serialize c1 raw-opts) (eb/serialize c1 compiled-opts))
               (bytes= c1 c2 raw-opts)
               (bytes= c1 c2 compiled-opts)))
      ;; Distinct custom types and plain vectors never collide
      (is (all-distinct? [c1 cb [1 {:a 1 :b 2}]] compiled-opts))))

  (testing "interface/superclass/super-interface BFS matching and exact > superclass > interface precedence"
    (let [iface-opts (eb/options {:encoders {IValPair (fn [^IValPair p] [(.getFirst p) (.getSecond p)])}})
          prec-opts (eb/options {:encoders {IValPair (fn [^IValPair p] [:iface (.getFirst p)])
                                            CustomType (fn [^CustomType c] [:exact (.-x c)])}})
          super-opts (eb/options {:encoders {java.util.EventObject (fn [^java.util.EventObject e] (.getSource e))
                                             java.lang.AutoCloseable (fn [^CustomCloseable c] (.-v c))}})
          ev1 (proxy [java.util.EventObject] [{:a 1 :b 2}])
          ev2 (proxy [java.util.EventObject] [{:b 2 :a 1}])]
      ;; Both CustomType and CustomTypeB match IValPair -> same matched class tag -> equal bytes
      (is (bytes= (->CustomType 1 :a) (->CustomTypeB 1.0 :a) iface-opts))
      ;; Exact match on CustomType wins over IValPair
      (is (not (bytes= (->CustomType 1 :a) (->CustomTypeB 1 :a) prec-opts)))
      ;; Superclass match (proxy subclass of EventObject)
      (is (bytes= ev1 ev2 super-opts))
      ;; Super-interface BFS match (CustomCloseable -> Closeable -> AutoCloseable)
      (is (bytes= (->CustomCloseable {:a 1 :b 2}) (->CustomCloseable {:b 2 :a 1}) super-opts))
      ;; Most-specific interface beats parent interface regardless of declaration order or subclass re-declaration
      (let [spec-opts (eb/options {:encoders {AutoCloseable (constantly :parent)
                                              Closeable (constantly :child)}})
            tie-opts (eb/options {:encoders {AutoCloseable (constantly :parent)
                                             Flushable (constantly :flush)
                                             Closeable (constantly :child)}})
            sub-redecl (proxy [ByteArrayInputStream AutoCloseable] [(byte-array 0)])]
        (is (all-equal? [(->CustomCloseable 1) (->ParentFirstCloseable 1) sub-redecl] spec-opts))
        (is (not (bytes= (->ParentFirstCloseable 1) (->OnlyAutoCloseable 1) spec-opts)))
        ;; Non-dominated unrelated interfaces preserve BFS declaration order (Flushable before Closeable)
        (is (bytes= (->ParentFlushableCloseable 1) (->OnlyFlushable 1) tie-opts))
        (is (not (bytes= (->ParentFlushableCloseable 1) (->CustomCloseable 1) tie-opts))))
      ;; Ad-hoc empty encoders map matches default / include-meta?
      (is (Arrays/equals ^bytes (eb/serialize [1 2]) ^bytes (eb/serialize [1 2] {:encoders {}})))
      (is (Arrays/equals ^bytes (eb/serialize (with-meta [1 2] {:m 1}) {:include-meta? true})
                         ^bytes (eb/serialize (with-meta [1 2] {:m 1}) {:include-meta? true :encoders {}})))
      ;; Unmatched custom or unsupported types still fail clearly with active custom options
      (is (thrown? IllegalArgumentException (eb/serialize (->CustomTypeB 1 2) {:encoders {CustomType (constantly 1)}})))
      (is (thrown? IllegalArgumentException (eb/serialize (atom 1) super-opts)))))

  (testing "custom encoders work for Delay, Volatile, Optional, ArrayDeque, PriorityQueue, and custom Map$Entry subtypes, while records ignore them"
    (let [opts (eb/options {:encoders {Volatile deref
                                       Delay deref
                                       Optional #(if (.isPresent ^Optional %) [:some (.get ^Optional %)] [:none])
                                       ArrayDeque vec
                                       PriorityQueue set
                                       CustomEntry (fn [^CustomEntry e] [(.getKey e) (.getValue e)])
                                       IValPair (fn [^IValPair p] [(.getFirst p) (.getSecond p)])}})
          custom-pmap-encoders (let [m {CustomType (fn [^CustomType c] [(.-x c) (.-y c)])}]
                                 (reify IPersistentMap
                                   (count [_] (count m))
                                   (seq [_] (seq m))))]
      (is (bytes= (volatile! {:a 1 :b 2}) (volatile! {:b 2 :a 1}) opts))
      (is (not (bytes= (volatile! 1) 1 opts)))
      (is (bytes= (delay [1 2]) (delay (list 1 2)) opts))
      (is (bytes= (Optional/of 1) (Optional/of 1.0) opts))
      (is (all-distinct? [(Optional/of 1) (Optional/empty) [:some 1] [:none]] opts))
      (is (bytes= (ArrayDeque. [1 2]) (ArrayDeque. [1.0 2N]) opts))
      (is (not (bytes= (ArrayDeque. [1 2]) [1 2] opts)))
      (is (bytes= (PriorityQueue. [3 1 2]) (PriorityQueue. [2 3 1]) opts))
      (is (not (bytes= (PriorityQueue. [1 2 3]) #{1 2 3} opts)))
      ;; Custom Map$Entry subtype overrides default Map$Entry encoding and stays distinct from [:a 1]
      (is (bytes= (->CustomEntry :a 1) (->CustomEntry :a 1.0) opts))
      (is (not (bytes= (->CustomEntry :a 1) [:a 1] opts)))
      (is (bytes= (Map/entry :a 1) [:a 1] opts))
      ;; defrecord implementing IValPair is IMeta -> uses built-in record encoding, not custom IValPair encoder
      (is (bytes= (->RecPair 1 2) (->RecPair 1.0 2) opts))
      (is (Arrays/equals (eb/serialize (->RecPair 1 2)) (eb/serialize (->RecPair 1 2) opts)))
      ;; Non-java.util.Map IPersistentMap accepted as :encoders map
      (is (bytes= (->CustomType 1 2) (->CustomType 1.0 2N) {:encoders custom-pmap-encoders}))))

  (testing "disallowed encoder keys (primitives, arrays, IMeta, dates, built-ins, standard collections, broad interfaces) fail clearly"
    (are [cls] (thrown? IllegalArgumentException (eb/options {:encoders {cls (constantly :x)}}))
      Long/TYPE
      Boolean/TYPE
      (class (byte-array 0))
      (class (object-array 0))
      (class (into-array String []))
      IMeta
      IObj
      Atom
      RecA
      Symbol
      Var
      clojure.lang.PersistentVector
      clojure.lang.APersistentMap
      clojure.lang.APersistentSet
      clojure.lang.APersistentVector
      clojure.lang.AMapEntry
      (class (eduction (map inc) [0]))
      (class (bean (Date. 0)))
      (class (vector-of :int))
      (class (seq (int-array [1])))
      Date
      Timestamp
      java.sql.Date
      Instant
      LocalDate
      ZoneId
      ZoneOffset
      java.time.temporal.TemporalAdjuster
      java.time.chrono.ChronoPeriod
      String
      Long
      Number
      BigInteger
      BigDecimal
      Ratio
      clojure.lang.Keyword
      UUID
      Pattern
      URI
      Class
      Enum
      DayOfWeek
      Object
      Serializable
      Comparable
      IFn
      IProxy
      IRecord
      IType
      Sequential
      Map
      Set
      List
      Queue
      Deque
      Map$Entry
      MapEntry
      HashMap
      ArrayList
      LinkedList
      HashSet
      PersistentQueue
      (class (List/of 1))
      (class (Set/of 1))
      (class (Map/of :a 1))
      AbstractMap$SimpleEntry
      javax.management.AttributeList
      javax.swing.UIDefaults
      java.awt.RenderingHints))

  (testing "custom encoders on ancestor interfaces never hijack built-in concrete types"
    (let [extra-ifaces (keep (fn [cn]
                               (try (Class/forName cn) (catch ClassNotFoundException _ nil)))
                             ["java.lang.constant.Constable" "java.lang.constant.ConstantDesc"])
          encoders (into {java.lang.reflect.Type (constantly :hijacked-type)
                          Callable (constantly :hijacked-callable)
                          Runnable (constantly :hijacked-runnable)}
                         (map (fn [c] [c (constantly :hijacked-const)]))
                         extra-ifaces)
          raw-opts {:encoders encoders}
          opts (eb/options raw-opts)]
      (are [v] (and (Arrays/equals ^bytes (eb/serialize v) ^bytes (eb/serialize v opts))
                    (Arrays/equals ^bytes (eb/serialize v) ^bytes (eb/serialize v raw-opts)))
        true
        (byte 1)
        (short 1)
        (int 1)
        1
        (float 1.0)
        1.0
        \a
        "hello"
        :kw
        'sym
        (eduction (map inc) [0 1 2])
        (bean (Date. 0))
        String
        #'clojure.core/inc
        DayOfWeek/MONDAY
        TimeUnit/SECONDS
        (Instant/ofEpochSecond 123)
        (LocalDate/of 2026 12 11)
        (LocalTime/of 9 30)
        (LocalDateTime/of 2026 12 11 9 30)
        (OffsetDateTime/parse "2026-01-01T00:00:00Z")
        (OffsetTime/parse "09:30:00Z")
        (ZonedDateTime/parse "2026-01-01T00:00:00Z[UTC]")
        ZoneOffset/UTC
        (Duration/ofSeconds 5)
        (Period/ofDays 3)
        (Year/of 2026)
        (YearMonth/of 2026 12)
        (MonthDay/of 12 11)
        (UUID/fromString "550e8400-e29b-41d4-a716-446655440000")
        (URI. "https://example.com")
        #"abc")
      (is (all-equal? [1 (byte 1) (short 1) (int 1) 1.0 (float 1.0)] opts))))

  (testing "invalid options, encoder configs, and cyclic/self-returning encoders fail clearly"
    (is (identical? (eb/options nil) (eb/options {})))
    (is (identical? (eb/options nil) (eb/options {:encoders {}})))
    (is (identical? (eb/options nil) (eb/options {:max-bigdecimal-scale nil})))
    (is (identical? (eb/options nil) (eb/options {:max-bigdecimal-scale 100000})))
    (is (identical? (eb/options nil) (eb/options {:numbers nil})))
    (is (identical? (eb/options nil) (eb/options {:numbers :value})))
    (is (identical? SerializerOptions/DEFAULT (SerializerOptions/compile false nil 100000)))
    (is (identical? SerializerOptions/DEFAULT (SerializerOptions/ephemeral false nil 100000)))
    (is (identical? (eb/options {:numbers :clojure}) (eb/options {:numbers :clojure})))
    (is (identical? (eb/options {:numbers :strict :include-meta? true})
                    (eb/options {:numbers :strict :include-meta? true})))
    (let [compiled (eb/options {:include-meta? true})]
      (is (identical? compiled (eb/options compiled))))

    (are [expr] (thrown? IllegalArgumentException (expr))
      #(eb/options :not-a-map)
      #(eb/options {:include-meta true})
      #(eb/options {:numbers :invalid})
      #(eb/options {:numbers "clojure"})
      #(eb/options {:numbers 1})
      #(eb/options {:numbers true})
      #(eb/serialize 1 {:numbers :invalid})
      #(equibytes.SerializerOptions/compile false nil 100000 -1)
      #(equibytes.SerializerOptions/compile false nil 100000 3)
      #(equibytes.SerializerOptions/ephemeral false nil 100000 -1)
      #(equibytes.SerializerOptions/ephemeral false nil 100000 3)
      #(eb/options {:max-bigdecimal-scale -1})
      #(eb/options {:max-bigdecimal-scale 1.5})
      #(eb/options {:max-bigdecimal-scale "100"})
      #(eb/options {:max-bigdecimal-scale (inc (long Integer/MAX_VALUE))})
      #(equibytes.SerializerOptions/compile false nil -1)
      #(equibytes.SerializerOptions/ephemeral false nil -1)
      #(eb/options {:encoders [:not-a-map]})
      #(eb/options {:encoders {nil identity}})
      #(eb/options {:encoders {:not-a-class identity}})
      #(eb/options {:encoders {CustomType nil}})
      #(eb/options {:encoders {CustomType "not-a-fn"}})
      #(eb/serialize [1 2] :not-opts)
      #(eb/serialize [1 2] {:include-meta true})
      #(eb/serialize [1 2] {:encoders [:not-a-map]})
      #(eb/serialize (->CustomType 1 2) {:encoders {CustomType identity}}))
    (is (thrown? StackOverflowError
                 (eb/serialize (->CustomType 1 2) {:encoders {CustomType (fn [x] [x])}})))))

(deftest framing-non-collision-test
  (testing "structurally distinct values never collide"
    (is (all-distinct?
          [nil [] {} #{} ""
           ["a" "bc"] ["ab" "c"] ["" "a"] ["a" ""]
           [1 [2 3]] [[1 2] 3] [1 2 3]
           {:a 1 :b 2} {:a [1 :b 2]} [[:a 1] [:b 2]]
           [1 2] #{1 2} {1 2}
           "abc" (seq "abc")]))))

(deftest write-to-sinks-test
  (let [sample {:a [1 0.1M (with-meta 'sym {:m 1}) (->CustomType 1 :x)]
                :b #{:x :y}
                :c (->RecA 1 2)
                :d (byte-array [9 8 7])}
        enc {CustomType (fn [^CustomType c] [(.-x c) (.-y c)])}]
    (are [opts] (let [expected (eb/serialize sample opts)
                      baos (ByteArrayOutputStream.)
                      md (MessageDigest/getInstance "SHA-256")
                      expected-hash (.digest (doto (MessageDigest/getInstance "SHA-256")
                                               (.update expected)))]
                  (eb/write-to baos sample opts)
                  (eb/write-to md sample opts)
                  (and (Arrays/equals expected (.toByteArray baos))
                       (Arrays/equals expected-hash (.digest md))))
      {:encoders enc}
      (eb/options {:encoders enc})
      (eb/options {:include-meta? true :encoders enc})))

  (testing "multi-chunk streaming (>16 KiB) matches serialize byte-for-byte in bounded chunks"
    (let [big-ascii (apply str (repeat 40000 "a"))
          big-utf8 (apply str (repeat 12000 "λ🚀"))
          big-bytes (byte-array 40000 (mapv unchecked-byte (range 40000)))
          big-booleans (boolean-array 25000 (mapv even? (range 25000)))
          big-shorts (short-array 15000 (mapv unchecked-short (range 15000)))
          big-chars (char-array 15000 (mapv #(char (mod % 128)) (range 15000)))
          big-ints (int-array 10000 (range 10000))
          big-longs (long-array 5000 (range 5000))
          big-floats (float-array 10000 (mapv float (range 10000)))
          big-doubles (double-array 5000 (mapv double (range 5000)))
          large-map {:z big-ascii :a big-longs :m big-utf8 :b (range 6000)}
          tied-map-1 {1 big-ascii, 1.0 big-utf8}
          tied-map-2 {1.0 big-utf8, 1 big-ascii}]
      (are [v] (let [expected (eb/serialize v)
                     baos (ByteArrayOutputStream.)
                     md (MessageDigest/getInstance "SHA-256")
                     expected-hash (.digest (doto (MessageDigest/getInstance "SHA-256")
                                              (.update expected)))]
                 (eb/write-to baos v)
                 (eb/write-to md v)
                 (and (Arrays/equals expected (.toByteArray baos))
                      (Arrays/equals expected-hash (.digest md))))
        big-ascii
        big-utf8
        (.repeat "a" 4096)
        (.repeat "a" 4097)
        (str (.repeat "a" 4095) "\uD800a")
        (str (.repeat "a" 4095) "🚀a")
        (str (.repeat "a" 4096) "λ")
        (str (apply str (repeat 20000 "a")) "λ")
        (str (.repeat "a" 10000) "λ" (.repeat "a" 10000))
        (str (.repeat "a" 50) "λ" (.repeat "a" 50))
        (vec (repeat 400 (str (apply str (repeat 40 "a")) "λ")))
        (apply str (repeat 63 "a"))
        (str (apply str (repeat 62 "a")) "λ")
        (keyword (str (apply str (repeat 62 "a")) "λ") "k")
        big-bytes
        big-booleans
        big-shorts
        big-chars
        big-ints
        big-longs
        big-floats
        big-doubles
        large-map
        (->RecA big-ascii big-longs)
        tied-map-1)

      ;; Colliding-key map still canonicalizes identically across insertion orders
      (is (bytes= tied-map-1 tied-map-2))

      ;; Verify internal streaming buffers flush in bounded (<= 16 KiB) chunks when
      ;; streaming generated output (strings, primitive arrays, seqs); pre-existing
      ;; byte[] values and buffered sorted slices intentionally pass through directly
      ;; via ByteBuf.writeDirect without redundant copying.
      (let [chunks (atom [])
            out (proxy [OutputStream] []
                  (write
                    ([b] (swap! chunks conj 1))
                    ([b off len] (swap! chunks conj len))))]
        (eb/write-to out large-map)
        (is (> (count @chunks) 2))
        (is (every? #(<= % 16384) @chunks)))))

  (testing "IOException from OutputStream propagates unwrapped"
    (let [failing-out (proxy [OutputStream] []
                        (write
                          ([_b] (throw (IOException. "disk full")))
                          ([_b _off _len] (throw (IOException. "disk full")))))]
      (is (thrown-with-msg? IOException #"disk full"
            (eb/write-to failing-out {:a 1})))))

  (testing "unsupported sink throws IllegalArgumentException"
    (is (thrown? IllegalArgumentException (eb/write-to :not-a-sink [1 2])))
    (is (thrown-with-msg? IllegalArgumentException #"null" (eb/write-to nil [1 2]))))

  (testing "Java entry points reject null arguments before serializing the value"
    (let [unsupported (Object.)
          opts SerializerOptions/DEFAULT]
      (are [message call] (thrown-with-msg? NullPointerException message (call))
        #"^options$" #(CanonicalSerializer/serialize unsupported nil)
        #"^options$" #(CanonicalSerializer/writeTo (ByteArrayOutputStream.) unsupported nil)
        #"^options$" #(CanonicalSerializer/updateDigest (MessageDigest/getInstance "SHA-256") unsupported nil)
        #"^out$" #(CanonicalSerializer/writeTo nil unsupported opts)
        #"^digest$" #(CanonicalSerializer/updateDigest nil unsupported opts)))))

(deftest fallback-clojure-interfaces-and-cycles-test
  (testing "non-java.util IPersistentMap, IPersistentSet, IRecord, and non-Iterable Sequential match standard equivalents"
    (let [mk-pmap (fn [backing]
                    (reify IPersistentMap
                      (count [_] (count backing))
                      (seq [_] (seq backing))))
          mk-pset (fn [backing]
                    (reify IPersistentSet
                      (count [_] (count backing))
                      (seq [_] (seq backing))))
          rec-pmap1 (reify IRecord
                      IPersistentMap
                      (count [_] 2)
                      (seq [_] (seq {:a 1 :b 2})))
          rec-jmap (proxy [java.util.AbstractMap IRecord] []
                     (entrySet [] #{(Map/entry :a 1) (Map/entry :b 2)}))
          ;; Under-reporting count/size collections exercise SortFrame slice/val array growth
          under-entries (mapv (fn [i] [i (* 2 i)]) (range 40))
          mk-under-pmap (fn [reported]
                          (reify IPersistentMap
                            (count [_] reported)
                            (seq [_] (seq (into {} under-entries)))))
          mk-under-pset (fn [reported]
                          (reify IPersistentSet
                            (count [_] reported)
                            (seq [_] (seq (set (range 40))))))
          mk-under-jset (fn [reported]
                          (proxy [java.util.AbstractSet] []
                            (size [] reported)
                            (iterator [] (.iterator ^Collection (vec (range 40))))))
          mk-under-jmap (fn [reported]
                          (proxy [java.util.AbstractMap] []
                            (size [] reported)
                            (entrySet [] (set (map (fn [[k v]] (Map/entry k v)) under-entries)))))
          mk-under-ikv (fn [reported]
                         (reify IPersistentMap
                           clojure.lang.IKVReduce
                           (count [_] reported)
                           (kvreduce [_ f init]
                             (reduce (fn [acc [k v]] (f acc k v)) init under-entries))))
          over-empty-pmap (reify IPersistentMap (count [_] 5) (seq [_] nil))
          over-empty-pset (reify IPersistentSet (count [_] 5) (seq [_] nil))
          over-empty-jset (proxy [java.util.AbstractSet] []
                            (size [] 5)
                            (iterator [] (.iterator ^Collection [])))
          over-empty-jmap (proxy [java.util.AbstractMap] []
                            (size [] 5)
                            (entrySet [] #{}))
          custom-seq (reify Sequential
                       clojure.lang.Seqable
                       (seq [_] (seq [1 2 3])))]
      ;; Prime thread-local SortFrame with a 32-element set (slices.length=32, vals=nil)
      ;; before serializing under-reporting maps (testing slices/vals capacity sync across reuse)
      (is (bytes= (set (range 32)) (HashSet. ^Collection (vec (range 32)))))
      (are [a b] (bytes= a b)
        (mk-pmap {}) {}
        (mk-pmap {:a 1}) {:a 1}
        (mk-pmap {:b 2 :a 1}) {:a 1 :b 2}
        (mk-pset #{}) #{}
        (mk-pset #{:a}) #{:a}
        (mk-pset #{:b :a}) #{:a :b}
        (mk-under-pmap 2) (into {} under-entries)
        (mk-under-pmap 1) (into {} under-entries)
        (mk-under-jmap 2) (into {} under-entries)
        (mk-under-jmap 1) (into {} under-entries)
        (mk-under-ikv 2) (into {} under-entries)
        (mk-under-ikv 1) (into {} under-entries)
        (mk-under-pset 2) (set (range 40))
        (mk-under-pset 1) (set (range 40))
        (mk-under-jset 2) (set (range 40))
        (mk-under-jset 1) (set (range 40))
        over-empty-pmap {}
        over-empty-pset #{}
        over-empty-jset #{}
        over-empty-jmap {}
        custom-seq [1 2 3])
      ;; Non-defrecord IRecord implementations stay distinct from plain maps
      (is (not (bytes= rec-pmap1 {:a 1 :b 2})))
      (is (not (bytes= rec-jmap {:a 1 :b 2})))
      (is (thrown? IllegalArgumentException
                   (eb/serialize rec-jmap {:encoders {(class rec-jmap) (constantly :x)}})))
      ;; Oversized map/set (> 4096 entries and > 64 KiB element) exercises SortFrame trimming
      (let [big-map (into {} (map (fn [i] [i i]) (range 4200)))
            big-set (into #{(apply str (repeat 70000 "x"))} (range 4200))]
        (is (bytes= big-map (into (sorted-map) big-map)))
        (is (bytes= big-set (HashSet. ^Collection (vec big-set)))))))

  (testing "cyclic structures throw StackOverflowError, while invalid Ratio/BigDecimal and bare markers throw IllegalArgumentException"
    (let [cyclic-list (ArrayList.)
          cyclic-arr (object-array 1)
          cyclic-map (doto (HashMap.) (.put :a 1))
          bare-record (reify IRecord)
          bare-sequential (reify Sequential)]
      (.add cyclic-list cyclic-list)
      (aset cyclic-arr 0 cyclic-arr)
      (.put cyclic-map :self cyclic-map)
      (are [v] (thrown? StackOverflowError (eb/serialize v))
        cyclic-list
        cyclic-arr
        cyclic-map)
      (are [v] (thrown? IllegalArgumentException (eb/serialize v))
        bare-record
        bare-sequential
        (Ratio. BigInteger/ONE BigInteger/ZERO)
        (Ratio. BigInteger/ZERO BigInteger/ZERO)
        (BigDecimal. BigInteger/ONE Integer/MIN_VALUE)
        (BigDecimal. (BigInteger/valueOf -1) Integer/MIN_VALUE)
        (BigDecimal. BigInteger/TEN Integer/MIN_VALUE)
        (BigDecimal. (.shiftLeft BigInteger/ONE 100) Integer/MIN_VALUE)
        (BigDecimal. BigInteger/ONE Integer/MAX_VALUE)
        (BigDecimal. BigInteger/ONE 100001)
        (BigDecimal. BigInteger/ONE -100001)))

    (testing "deep non-cyclic nesting (including > 64-deep PersistentHashMap keys) serializes cleanly"
      (let [nested-phm-keys (reduce (fn [acc i] (assoc (zipmap (range 20) (range 20)) acc i))
                                    :leaf
                                    (range 70))
            nested-jmaps (reduce (fn [acc i] (doto (HashMap.) (.put :a i) (.put :b acc)))
                                 :leaf
                                 (range 1100))
            nested-cmaps (reduce (fn [acc i] {:a i :b acc})
                                 :leaf
                                 (range 1100))]
        (is (bytes= nested-phm-keys nested-phm-keys))
        (is (bytes= nested-jmaps nested-cmaps))))

    (testing ":max-bigdecimal-scale option controls BigDecimal scale limit"
      (let [zero-opts (eb/options {:max-bigdecimal-scale 0})
            scale5-opts (eb/options {:max-bigdecimal-scale 5})
            max-opts (eb/options {:max-bigdecimal-scale Integer/MAX_VALUE})]
        (are [a b opts] (bytes= a b opts)
          (BigDecimal. BigInteger/ZERO Integer/MAX_VALUE) 0 zero-opts
          (BigDecimal. BigInteger/ZERO Integer/MIN_VALUE) 0 zero-opts
          1.0000M 1 zero-opts
          1e-5M 1/100000 scale5-opts
          1e5M 100000 scale5-opts
          1e-5M 1/100000 {:max-bigdecimal-scale 5}
          (BigDecimal. BigInteger/ONE 100001) (BigDecimal. BigInteger/ONE 100001) {:max-bigdecimal-scale 100001}
          (BigDecimal. BigInteger/ONE -100001) (BigDecimal. BigInteger/ONE -100001) {:max-bigdecimal-scale 100001})
        (are [v opts] (thrown? IllegalArgumentException (eb/serialize v opts))
          0.1M zero-opts
          1e1M zero-opts
          1e-6M scale5-opts
          1e6M scale5-opts
          1e-6M {:max-bigdecimal-scale 5}
          (BigDecimal. BigInteger/ONE Integer/MAX_VALUE) max-opts
          (BigDecimal. BigInteger/ONE Integer/MIN_VALUE) max-opts
          (BigDecimal. BigInteger/ONE 700000000) max-opts
          (BigDecimal. BigInteger/ONE -700000000) max-opts)))))

(deftest golden-wire-format-test
  (let [hex (fn [^bytes bs]
              (apply str (map #(format "%02x" (bit-and 0xff %)) bs)))]
    (is (= {:nil "00"
            :false "01"
            :true "02"
            :zero "030100"
            :neg-one "0301ff"
            :int-128 "03020080"
            :tenth "040101010a"
            :pos-inf "05"
            :nan "07"
            :char-a "080061"
            :str-hi "09046869"
            :str-lambda "090303bb"
            :kw "0a056e73026b"
            :sym "0b056e730273"
            :vec "0c030101030102ff"
            :map "0e0a0002610301010a000262030102ff"
            :set "0d0a0002610a000262ff"
            :uuid "11550e8400e29b41d4a716446655440000"
            :var "2418636c6f6a7572652e636f726506696e63"
            :bytes "2703010203"}
           (update-vals
             {:nil nil
              :false false
              :true true
              :zero 0
              :neg-one -1
              :int-128 128
              :tenth 0.1
              :pos-inf ##Inf
              :nan ##NaN
              :char-a \a
              :str-hi "hi"
              :str-lambda "λ"
              :kw :ns/k
              :sym 'ns/s
              :vec [1 2]
              :map {:b 2 :a 1}
              :set #{:b :a}
              :uuid (UUID/fromString "550e8400-e29b-41d4-a716-446655440000")
              :var #'clojure.core/inc
              :bytes (byte-array [1 2 3])}
             (comp hex eb/serialize))))))

(deftest randomized-equivalence-property-test
  (let [rng (Random. 42)
        cmp (custom-any-comparator)
        gen-leaf (fn []
                   (case (.nextInt rng 9)
                     0 nil
                     1 (.nextBoolean rng)
                     2 (- (.nextInt rng 200) 100)
                     3 (/ (inc (.nextInt rng 9)) 10)
                     4 (nth ["a" "café" "λ🚀" "" (apply str (repeat 70 "x"))] (.nextInt rng 5))
                     5 (nth [:a :b :ns/k :z] (.nextInt rng 4))
                     6 (nth ['s 'ns/s] (.nextInt rng 2))
                     7 (nth [\a \λ] (.nextInt rng 2))
                     8 (Date. (long (.nextInt rng 100000)))))
        gen-val (fn gen-val [depth]
                  (if (or (<= depth 0) (< (.nextInt rng 10) 4))
                    (gen-leaf)
                    (case (.nextInt rng 4)
                      0 (vec (repeatedly (.nextInt rng 5) #(gen-val (dec depth))))
                      1 (set (repeatedly (.nextInt rng 5) #(gen-val (dec depth))))
                      2 (into {} (repeatedly (.nextInt rng 5)
                                             #(vector (gen-val (dec depth)) (gen-val (dec depth)))))
                      3 (->RecA (gen-val (dec depth)) (gen-val (dec depth))))))
        rewrite (fn rewrite [v]
                  (let [maybe-meta (fn [x]
                                     (if (and (instance? IObj x) (.nextBoolean rng))
                                       (with-meta x {:rand (.nextInt rng 1000)})
                                       x))]
                    (cond
                      (integer? v)
                      (let [l (long v)]
                        (case (.nextInt rng 5)
                          0 l
                          1 (bigint l)
                          2 (double l)
                          3 (BigDecimal/valueOf l)
                          4 (Ratio. (BigInteger/valueOf (* 2 l)) (BigInteger/valueOf 2))))

                      (instance? Ratio v)
                      (let [^Ratio r v]
                        (if (and (= (.denominator r) BigInteger/TEN) (.nextBoolean rng))
                          (BigDecimal. (.numerator r) 1)
                          (double v)))

                      (instance? Date v)
                      (Timestamp. (.getTime ^Date v))

                      (instance? RecA v)
                      (maybe-meta (map->RecA (into {} (shuffle (map (fn [[k x]] [k (rewrite x)]) v)))))

                      (map? v)
                      (let [entries (shuffle (mapv (fn [[k x]] [(rewrite k) (rewrite x)]) v))]
                        (maybe-meta
                          (case (.nextInt rng 4)
                            0 (into {} entries)
                            1 (into (sorted-map-by cmp) entries)
                            2 (reduce (fn [^LinkedHashMap m [k x]] (.put m k x) m) (LinkedHashMap.) entries)
                            3 (reduce (fn [^TreeMap m [k x]] (.put m k x) m) (TreeMap. cmp) entries))))

                      (set? v)
                      (let [elems (shuffle (mapv rewrite v))]
                        (maybe-meta
                          (case (.nextInt rng 4)
                            0 (set elems)
                            1 (into (sorted-set-by cmp) elems)
                            2 (LinkedHashSet. ^Collection elems)
                            3 (doto (TreeSet. cmp) (.addAll elems)))))

                      (vector? v)
                      (let [elems (mapv rewrite v)]
                        (maybe-meta
                          (case (.nextInt rng 4)
                            0 elems
                            1 (apply list elems)
                            2 (lazy-seq elems)
                            3 (ArrayList. ^Collection elems))))

                      :else (maybe-meta v))))]
    (dotimes [_ 80]
      (let [v1 (gen-val 3)
            v2 (rewrite v1)
            b1 (eb/serialize v1)
            b2 (eb/serialize v2)
            baos (ByteArrayOutputStream.)
            md (MessageDigest/getInstance "SHA-256")
            expected-hash (.digest (doto (MessageDigest/getInstance "SHA-256") (.update b1)))]
        (eb/write-to baos v2)
        (eb/write-to md v2)
        (is (Arrays/equals b1 b2) (str "Mismatch for " (pr-str v1) " vs " (pr-str v2)))
        (is (Arrays/equals b1 (.toByteArray baos)))
        (is (Arrays/equals expected-hash (.digest md)))))))

(deftest concurrent-compiled-options-test
  (let [opts (eb/options {:encoders {CustomType (fn [^CustomType c] [(.-x c) (.-y c)])
                                     IValPair (fn [^IValPair p] [:pair (.getFirst p) (.getSecond p)])
                                     CustomEntry (fn [^CustomEntry e] [(.getKey e) (.getValue e)])}})
        sample {:a (->CustomType 1 "hello")
                :b (->CustomTypeB 2 "λ🚀")
                :c (->CustomEntry :k 0.1M)
                :d (->RecPair 3 4)
                :e #{1 2 3}}
        expected (eb/serialize sample opts)
        pool (Executors/newFixedThreadPool 8)]
    (try
      (let [futs (mapv (fn [_]
                         (.submit pool ^Callable
                                  (fn []
                                    (dotimes [_ 50]
                                      (assert (Arrays/equals expected (eb/serialize sample opts))))
                                    true)))
                       (range 8))]
        (is (every? true? (map #(.get ^java.util.concurrent.Future %) futs))))
      (finally
        (.shutdownNow pool)))))

(deftest thread-local-reuse-safety-test
  (testing "re-entrant serialize/write-to inside a custom encoder does not corrupt the outer buffer"
    (let [reentrant-opts (eb/options
                           {:encoders
                            {CustomType
                             (fn [^CustomType c]
                               (let [baos (ByteArrayOutputStream.)]
                                 (eb/write-to baos (.-y c))
                                 [(eb/serialize (.-x c)) (.toByteArray baos)]))}})
          v1 {:outer [1 (->CustomType {:a 1 :b 2} #{:x :y}) 3] :z :ok}
          v2 {:z :ok :outer [1 (->CustomType {:b 2 :a 1} #{:y :x}) 3]}
          b1 (eb/serialize v1 reentrant-opts)
          b2 (eb/serialize v2 reentrant-opts)
          baos (ByteArrayOutputStream.)]
      (eb/write-to baos v2 reentrant-opts)
      (is (Arrays/equals b1 b2))
      (is (Arrays/equals b1 (.toByteArray baos)))))

  (testing "alternating options, modes, and oversized outputs do not leak state across calls"
    (let [x (with-meta {:b 2 :a 1} {:m 1})
          meta-opts (eb/options {:include-meta? true})
          c1-opts {:encoders {CustomType (fn [^CustomType c] [:v1 (.-x c)])}}
          c2-opts {:encoders {CustomType (fn [^CustomType c] [:v2 (.-x c)])}}
          no-meta-ref (eb/serialize {:a 1 :b 2})
          with-meta-ref (eb/serialize x meta-opts)
          c1-ref (eb/serialize (->CustomType 1 2) c1-opts)
          c2-ref (eb/serialize (->CustomType 1 2) c2-opts)]
      ;; Huge serialize (> 64 KiB) followed by bounded streaming write-to must still flush <= 16 KiB chunks
      (eb/serialize (apply str (repeat 80000 "a")))
      (let [chunks (atom [])
            out (proxy [OutputStream] []
                  (write
                    ([_b] (swap! chunks conj 1))
                    ([_b _off len] (swap! chunks conj len))))]
        (eb/write-to out {:k (apply str (repeat 40000 "b"))})
        (is (> (count @chunks) 2))
        (is (every? #(<= % 16384) @chunks)))

      ;; Huge serialize (> 64 KiB) followed by write-to MessageDigest trims buffer to <= 16 KiB
      (eb/serialize (apply str (repeat 40000 "a")))
      (let [v [(apply str (repeat 500 "a")) (byte-array 16000)]
            expected (eb/serialize v)
            expected-hash (.digest (doto (MessageDigest/getInstance "SHA-256") (.update expected)))
            md (MessageDigest/getInstance "SHA-256")
            baos (ByteArrayOutputStream.)]
        (eb/write-to md v)
        ;; Also test streaming flush + grow from a freshly trimmed 512B buffer
        (eb/serialize (apply str (repeat 80000 "a")))
        (eb/write-to baos v)
        (is (Arrays/equals expected-hash (.digest md)))
        (is (Arrays/equals expected (.toByteArray baos))))

      ;; Alternating :include-meta? and custom :encoders must never leak options
      (dotimes [_ 5]
        (is (Arrays/equals with-meta-ref (eb/serialize x meta-opts)))
        (is (Arrays/equals no-meta-ref (eb/serialize x)))
        (is (Arrays/equals c1-ref (eb/serialize (->CustomType 1 2) c1-opts)))
        (is (Arrays/equals c2-ref (eb/serialize (->CustomType 1 2) c2-opts))))

      ;; Fresh thread: 32-element set (slices=32, vals=null) followed by under-reporting maps,
      ;; plus under-reporting sets on a clean frame to exercise slice growth
      (let [entries (mapv (fn [i] [i (* 2 i)]) (range 40))
            expected-map (eb/serialize (into {} entries))
            expected-set (eb/serialize (set (range 40)))
            under-pmap (reify IPersistentMap
                         (count [_] 2)
                         (seq [_] (seq (into {} entries))))
            under-jmap (proxy [java.util.AbstractMap] []
                         (size [] 2)
                         (entrySet [] (set (map (fn [[k v]] (Map/entry k v)) entries))))
            under-ikv (reify IPersistentMap
                        clojure.lang.IKVReduce
                        (count [_] 2)
                        (kvreduce [_ f init]
                          (reduce (fn [acc [k v]] (f acc k v)) init entries)))
            under-pset (reify IPersistentSet
                         (count [_] 2)
                         (seq [_] (seq (set (range 40)))))
            under-jset (proxy [java.util.AbstractSet] []
                         (size [] 2)
                         (iterator [] (.iterator ^Collection (vec (range 40)))))
            run-on-fresh-thread (fn [f]
                                  (let [p (promise)]
                                    (.start (Thread. ^Runnable
                                                     (fn []
                                                       (deliver p (try [:ok (f)]
                                                                       (catch Throwable t [:err t]))))))
                                    (let [[status v] @p]
                                      (if (= status :ok) v (throw v)))))]
        (is (every? #(Arrays/equals expected-map ^bytes %)
                    (for [m [under-pmap under-jmap under-ikv]]
                      (run-on-fresh-thread
                        (fn []
                          (eb/serialize (set (range 32)))
                          (eb/serialize m))))))
        (is (every? #(Arrays/equals expected-set ^bytes %)
                    (for [s [under-pset under-jset]]
                      (run-on-fresh-thread #(eb/serialize s))))))))

  (testing "throwing mid-serialization leaves parked serializer clean for subsequent calls"
    (let [ref-val {:a #{1 2 3} :b [4 5 {:c 6 :d 7}]}
          ref-bytes (eb/serialize ref-val)
          cyclic (ArrayList.)
          failing-out (proxy [OutputStream] []
                        (write
                          ([_b] (throw (IOException. "boom")))
                          ([_b _off _len] (throw (IOException. "boom")))))]
      (.add cyclic cyclic)
      ;; Throw inside nested map/set (scratch buffers acquired)
      (is (thrown? IllegalArgumentException (eb/serialize {:a 1 :b #{:x (atom 1)}})))
      (is (Arrays/equals ref-bytes (eb/serialize ref-val)))
      ;; Throw while serializing a map key across >= 2-entry IKV, Java, and fallback IPersistentMap paths
      (let [bad-pmap (reify IPersistentMap
                       (count [_] 2)
                       (seq [_] (seq {(atom 1) :a :b 2})))]
        (are [m] (and (try (eb/serialize m) false (catch IllegalArgumentException _ true))
                      (Arrays/equals ref-bytes (eb/serialize ref-val)))
          {(atom 1) :a :b 2}
          (doto (HashMap.) (.put (atom 1) :a) (.put :b 2))
          bad-pmap))
      ;; Throw on cycle (StackOverflowError unwinds active frames cleanly)
      (let [cyclic-map (doto (HashMap.) (.put :a 1))]
        (.put cyclic-map :self cyclic-map)
        (is (thrown? StackOverflowError (eb/serialize cyclic)))
        (is (Arrays/equals ref-bytes (eb/serialize ref-val)))
        (is (thrown? StackOverflowError (eb/serialize cyclic-map)))
        (is (Arrays/equals ref-bytes (eb/serialize ref-val))))
      ;; Throw on failing OutputStream (sink attached)
      (is (thrown? IOException (eb/write-to failing-out ref-val)))
      (let [baos (ByteArrayOutputStream.)]
        (eb/write-to baos ref-val)
        (is (Arrays/equals ref-bytes (eb/serialize ref-val)))
        (is (Arrays/equals ref-bytes (.toByteArray baos)))))))

(deftest unsupported-types-test
  (testing "mutable, identity, and unsupported types fail clearly with IllegalArgumentException"
    (are [v] (thrown? IllegalArgumentException (eb/serialize v))
      (->CustomType 1 2)
      (atom 1)
      (volatile! 1)
      (ref 1)
      (agent 1)
      (delay 1)
      (promise)
      (Optional/of 1)
      (Optional/empty)
      (ArrayDeque. [1 2])
      (PriorityQueue. [1 2])
      (URL. "https://example.com")
      (Var/create 42)
      inc)))
