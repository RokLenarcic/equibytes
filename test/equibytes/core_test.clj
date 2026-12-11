(ns equibytes.core-test
  (:require [clojure.test :refer [deftest is testing are]]
            [equibytes.core :as eb])
  (:import [clojure.lang PersistentQueue Ratio]
           [java.io ByteArrayOutputStream]
           [java.math BigDecimal BigInteger]
           [java.security MessageDigest]
           [java.time Instant]
           [java.util ArrayList Arrays Comparator Date HashMap HashSet
                      LinkedHashMap LinkedHashSet LinkedList TreeMap TreeSet UUID]))

(defrecord RecA [a b])
(defrecord RecB [a b])
(deftype CustomType [x y])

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
    (is (all-distinct?
          [nil false true 0 1 "" "\u0000" \u0000 \a "a" :a 'a
           :a/b (keyword nil "a/b") (keyword "" "a")
           (keyword "a/b" "c") (keyword "a" "b/c") "a/b"
           'a/b (symbol nil "a/b") (symbol "" "a")
           (symbol "a/b" "c") (symbol "a" "b/c")
           "\uD800" "\uD801" "\uFFFD"]))))

(deftest numbers-equivalence-test
  (testing "equivalent numeric values across types serialize identically"
    (are [group] (all-equal? group)
      [0 (byte 0) (short 0) (int 0) 0N BigInteger/ZERO 0.0 -0.0 (float 0.0) (float -0.0)
       0M 0.0M 0.000M (Ratio. BigInteger/ZERO BigInteger/ONE)]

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
      [Double/MIN_VALUE (BigDecimal/valueOf Double/MIN_VALUE)]
      [Double/MAX_VALUE (BigDecimal/valueOf Double/MAX_VALUE)]

      ;; Large-unscaled BigDecimal (positive & negative, even & odd branches)
      [123456789012345678901234567890.5M (+ 123456789012345678901234567890N 1/2)]
      [123456789012345678901234567890.2M (+ 123456789012345678901234567890N 1/5)]
      [-123456789012345678901234567890.5M (- -123456789012345678901234567890N 1/2)]
      [-123456789012345678901234567890.2M (- -123456789012345678901234567890N 1/5)]

      [##Inf Float/POSITIVE_INFINITY]
      [##-Inf Float/NEGATIVE_INFINITY]
      [##NaN Float/NaN (Double/longBitsToDouble 0x7ff8000000000001)]))

  (testing "distinct numeric values stay distinct"
    (is (all-distinct?
          [##-Inf Long/MIN_VALUE -129 -128 -1 -1/2 0 1/3 0.3333333333333333
           (float 0.1) (double 0.1) (+ 0.1 0.2) 0.3M 1 127 128
           9007199254740992 9007199254740993 Long/MAX_VALUE ##Inf ##NaN]))))

(deftest sequential-collections-test
  (testing "equal sequential collections serialize identically"
    (are [group] (all-equal? group)
      [[] '() (lazy-seq []) PersistentQueue/EMPTY (ArrayList.) (LinkedList.)]

      [[1 2 3]
       '(1 2 3)
       (range 1 4)
       (lazy-seq [1 2 3])
       (into PersistentQueue/EMPTY [1 2 3])
       (ArrayList. [1 2 3])
       (LinkedList. [1 2 3])
       (subvec [0 1 2 3 4] 1 4)
       (ArrayList. [(int 1) (short 2) 3N])]

      [(first {:a 1}) [:a 1] '(:a 1)]
      [(seq "abc") [\a \b \c] '(\a \b \c)])))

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
        [#{} (hash-set) (sorted-set) (HashSet.) (LinkedHashSet.) (TreeSet.)]
        [#{:x} (sorted-set :x) (HashSet. [:x]) (TreeSet. [:x])]

        [#{:a :b :c}
         (hash-set :c :a :b)
         (sorted-set :c :b :a)
         (sorted-set-by rev :a :b :c)
         (HashSet. [:b :c :a])
         (LinkedHashSet. [:c :a :b])
         (TreeSet. [:b :a :c])
         (doto (TreeSet. rev) (.add :a) (.add :b) (.add :c))]

        ;; Large set (> 16 elements to exercise mergeSort path)
        [(set (range 50))
         (set (reverse (range 50)))
         (into (sorted-set-by rev) (range 50))
         (LinkedHashSet. (vec (shuffle (range 50))))]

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
             (LinkedHashSet. rev-items)
             (into (sorted-set-by cmp) items)
             (doto (TreeSet. cmp) (.addAll rev-items))])))))

(deftest maps-canonicalization-test
  (testing "maps are independent of order, implementation, and comparator"
    (let [rev (reify Comparator (compare [_ a b] (compare b a)))
          large-entries (mapv (fn [i] [(keyword (str "k" i)) i]) (range 40))]
      (are [group] (all-equal? group)
        [{} (hash-map) (array-map) (sorted-map) (HashMap.) (LinkedHashMap.) (TreeMap.)]
        [{:a 1} (sorted-map :a 1) (doto (HashMap.) (.put :a 1)) (doto (TreeMap.) (.put :a 1))]

        [{:a 1 :b 2 :c 3}
         (array-map :c 3 :a 1 :b 2)
         (hash-map :b 2 :c 3 :a 1)
         (struct (create-struct :a :b :c) 1 2 3)
         (sorted-map :c 3 :b 2 :a 1)
         (sorted-map-by rev :a 1 :b 2 :c 3)
         (doto (HashMap.) (.put :b 2) (.put :c 3) (.put :a 1))
         (doto (LinkedHashMap.) (.put :c 3) (.put :a 1) (.put :b 2))
         (doto (TreeMap.) (.put :b 2) (.put :a 1) (.put :c 3))
         (doto (TreeMap. rev) (.put :a 1) (.put :b 2) (.put :c 3))]

        ;; Large map (> 16 entries to exercise mergeSort path)
        [(into {} large-entries)
         (into {} (reverse large-entries))
         (into (sorted-map-by rev) large-entries)
         (reduce (fn [^LinkedHashMap m [k v]] (.put m k v) m)
                 (LinkedHashMap.)
                 (shuffle large-entries))]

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

  (testing "deeply nested unordered collections (> 4 nesting depths)"
    (let [m1 {:a #{{:b1 {1 #{{:c {:d 1 :e 2}} {:c {:d 3 :e 4}}}
                         2 {:z 9 :y 8}}}
                   {:b2 {2 {:y 8 :z 9}
                         1 #{{:c {:e 4 :d 3}} {:c {:e 2 :d 1}}}}}}
              :x [#{3 2 1} {:p 1 :q 2}]}
          m2 {:x [#{1 3 2} {:q 2 :p 1}]
              :a #{{:b2 {1 #{{:c {:e 2 :d 1}} {:c {:e 4 :d 3}}}
                         2 {:z 9 :y 8}}}
                   {:b1 {2 {:y 8 :z 9}
                         1 #{{:c {:e 4 :d 3}} {:c {:d 1 :e 2}}}}}}}]
      (is (= m1 m2))
      (is (bytes= m1 m2)))))

(deftest records-test
  (testing "equal records serialize identically regardless of extra-key order"
    (are [group] (all-equal? group)
      [(->RecA 1 2) (map->RecA {:b 2 :a 1}) (->RecA 1.0 2N)]
      [(assoc (->RecA 1 2) :c 3 :d 4) (assoc (->RecA 1 2) :d 4 :c 3)]
      [(->RecA nil nil) (map->RecA {:a nil :b nil})]))

  (testing "records are distinct from plain maps and other record classes"
    (is (all-distinct? [(->RecA 1 2) (->RecB 1 2) {:a 1 :b 2}]))))

(deftest metadata-test
  (testing "metadata is ignored by default"
    (are [a b] (bytes= a b)
      (with-meta [1 2] {:a 1}) [1 2]
      (with-meta {:x 1} {:m 1}) {:x 1}
      (with-meta #{1 2} {:m 1}) #{2 1}
      (with-meta 'sym {:tag 'String}) 'sym
      (with-meta (->RecA 1 2) {:m 1}) (->RecA 1 2)))

  (testing "metadata is included and canonicalized when :include-meta? is true"
    (let [opts {:include-meta? true}]
      (are [group] (all-equal? group opts)
        [(with-meta [1 2] {:a 1 :b 2})
         (with-meta '(1 2) {:b 2 :a 1})]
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
            opts)))))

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
  (let [sample {:a [1 0.1M (with-meta 'sym {:m 1})]
                :b #{:x :y}
                :c (->RecA 1 2)}]
    (are [opts] (let [expected (eb/serialize sample opts)
                      baos (ByteArrayOutputStream.)
                      md (MessageDigest/getInstance "SHA-256")
                      expected-hash (.digest (doto (MessageDigest/getInstance "SHA-256")
                                               (.update expected)))]
                  (eb/write-to baos sample opts)
                  (eb/write-to md sample opts)
                  (and (Arrays/equals expected (.toByteArray baos))
                       (Arrays/equals expected-hash (.digest md))))
      nil
      {:include-meta? false}
      {:include-meta? true}))

  (testing "unsupported sink throws IllegalArgumentException"
    (is (thrown? IllegalArgumentException (eb/write-to :not-a-sink [1 2])))))

(deftest unsupported-types-test
  (testing "unresolved and custom types fail clearly with IllegalArgumentException"
    (are [v] (thrown? IllegalArgumentException (eb/serialize v))
      (->CustomType 1 2)
      (Date.)
      (Instant/now)
      (UUID/randomUUID)
      (byte-array [1 2 3])
      inc)))
