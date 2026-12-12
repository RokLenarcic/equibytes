package equibytes;

import clojure.lang.AFn;
import clojure.lang.Associative;
import clojure.lang.BigInt;
import clojure.lang.Counted;
import clojure.lang.IFn;
import clojure.lang.IHashEq;
import clojure.lang.IKVReduce;
import clojure.lang.ILookup;
import clojure.lang.IMapEntry;
import clojure.lang.IMeta;
import clojure.lang.IPersistentCollection;
import clojure.lang.IPersistentList;
import clojure.lang.IPersistentMap;
import clojure.lang.IPersistentSet;
import clojure.lang.IPersistentVector;
import clojure.lang.IProxy;
import clojure.lang.IRecord;
import clojure.lang.IReduce;
import clojure.lang.IReduceInit;
import clojure.lang.ISeq;
import clojure.lang.IType;
import clojure.lang.Indexed;
import clojure.lang.Keyword;
import clojure.lang.MapEntry;
import clojure.lang.Named;
import clojure.lang.Ratio;
import clojure.lang.ReaderConditional;
import clojure.lang.Reversible;
import clojure.lang.Seqable;
import clojure.lang.Sequential;
import clojure.lang.TaggedLiteral;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.chrono.ChronoLocalDate;
import java.time.chrono.ChronoLocalDateTime;
import java.time.chrono.ChronoPeriod;
import java.time.chrono.ChronoZonedDateTime;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalAdjuster;
import java.time.temporal.TemporalAmount;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.RandomAccess;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Immutable serialization configuration.
 *
 * Pre-compiled instances created via {@link #compile(boolean, Map, int, int)} back custom
 * encoder inheritance lookup with a lock-free {@link ClassValue} cache.
 */
public final class SerializerOptions {
    public static final int DEFAULT_MAX_BIGDECIMAL_SCALE = 100_000;
    public static final int NUMBER_POLICY_VALUE = 0;
    public static final int NUMBER_POLICY_CLOJURE = 1;
    public static final int NUMBER_POLICY_STRICT = 2;
    private static final int NUMBER_POLICY_COUNT = 3;

    private static final SerializerOptions[] DEFAULT_CACHE = new SerializerOptions[NUMBER_POLICY_COUNT * 2];

    static {
        for (int p = 0; p < NUMBER_POLICY_COUNT; p++) {
            DEFAULT_CACHE[p << 1] = new SerializerOptions(false, null, DEFAULT_MAX_BIGDECIMAL_SCALE, p, false);
            DEFAULT_CACHE[(p << 1) | 1] = new SerializerOptions(true, null, DEFAULT_MAX_BIGDECIMAL_SCALE, p, false);
        }
    }

    public static final SerializerOptions DEFAULT = DEFAULT_CACHE[NUMBER_POLICY_VALUE << 1];
    public static final SerializerOptions DEFAULT_WITH_META = DEFAULT_CACHE[(NUMBER_POLICY_VALUE << 1) | 1];

    private static final ResolvedHandler[] BUILTIN_HANDLERS_NO_META =
            new ResolvedHandler[CanonicalSerializer.KIND_COUNT];
    private static final ResolvedHandler[] BUILTIN_HANDLERS_WITH_META =
            new ResolvedHandler[CanonicalSerializer.KIND_COUNT];

    private static final Set<Class<?>> DISALLOWED_ENCODER_KEYS = Set.of(
            // Broad Java base types & interfaces
            Object.class,
            Serializable.class,
            Cloneable.class,
            Comparable.class,
            CharSequence.class,
            Iterable.class,
            Collection.class,
            RandomAccess.class,
            Number.class,
            // Boxed primitives & built-in numbers
            Boolean.class,
            Byte.class,
            Short.class,
            Character.class,
            Integer.class,
            Long.class,
            Float.class,
            Double.class,
            BigInt.class,
            Ratio.class,
            // Built-in scalars & value types
            String.class,
            Keyword.class,
            UUID.class,
            Pattern.class,
            URI.class,
            Class.class,
            TaggedLiteral.class,
            ReaderConditional.class,
            // Built-in java.time types & broad temporal interfaces
            Instant.class,
            LocalDate.class,
            LocalTime.class,
            LocalDateTime.class,
            OffsetDateTime.class,
            OffsetTime.class,
            ZonedDateTime.class,
            Duration.class,
            Period.class,
            Year.class,
            YearMonth.class,
            MonthDay.class,
            Temporal.class,
            TemporalAccessor.class,
            TemporalAdjuster.class,
            TemporalAmount.class,
            ChronoLocalDate.class,
            ChronoLocalDateTime.class,
            ChronoPeriod.class,
            ChronoZonedDateTime.class,
            // Standard collection interfaces
            Map.class,
            Set.class,
            List.class,
            Queue.class,
            Deque.class,
            Map.Entry.class,
            // Broad Clojure interfaces & structural types
            IFn.class,
            AFn.class,
            IProxy.class,
            IType.class,
            Named.class,
            Sequential.class,
            Seqable.class,
            ISeq.class,
            IPersistentCollection.class,
            IPersistentMap.class,
            IPersistentSet.class,
            IPersistentVector.class,
            IPersistentList.class,
            IMapEntry.class,
            MapEntry.class,
            Associative.class,
            ILookup.class,
            Counted.class,
            Indexed.class,
            Reversible.class,
            IHashEq.class,
            IKVReduce.class,
            IReduce.class,
            IReduceInit.class
    );

    static {
        for (int k = 0; k < CanonicalSerializer.KIND_COUNT; k++) {
            BUILTIN_HANDLERS_NO_META[k] = new ResolvedHandler(k, null, null);
            BUILTIN_HANDLERS_WITH_META[k] = new ResolvedHandler(k | CanonicalSerializer.BIT_IMETA, null, null);
        }
    }

    final boolean includeMeta;
    final Map<Class<?>, IFn> encoders;
    final int maxBigDecimalScale;
    final int numberPolicy;
    final ClassValue<ResolvedHandler> classCache;

    static final class ResolvedHandler {
        final int kind;
        final String customTypeId;
        final byte[] customHeader;
        final IFn customFn;

        ResolvedHandler(int kind, String customTypeId, IFn customFn) {
            this.kind = kind;
            this.customTypeId = customTypeId;
            this.customHeader = (customTypeId != null)
                    ? ByteBuf.encodeTaggedString(WireTags.TAG_CUSTOM, customTypeId)
                    : null;
            this.customFn = customFn;
        }
    }

    private static final class CustomClassValue extends ClassValue<ResolvedHandler> {
        private final Map<Class<?>, IFn> encoders;

        CustomClassValue(Map<Class<?>, IFn> encoders) {
            this.encoders = encoders;
        }

        @Override
        protected ResolvedHandler computeValue(Class<?> cls) {
            return resolve(cls, encoders);
        }
    }

    private SerializerOptions(
            boolean includeMeta,
            Map<Class<?>, IFn> encoders,
            int maxBigDecimalScale,
            int numberPolicy,
            boolean persistentCache) {
        this.includeMeta = includeMeta;
        this.encoders = encoders;
        this.maxBigDecimalScale = maxBigDecimalScale;
        this.numberPolicy = numberPolicy;
        this.classCache = (encoders != null && persistentCache) ? new CustomClassValue(encoders) : null;
    }

    /**
     * Compiles a reusable options instance with a persistent {@link ClassValue} cache
     * for custom encoder dispatch.
     */
    public static SerializerOptions compile(boolean includeMeta, Map<?, ?> rawEncoders, int maxBigDecimalScale) {
        return compile(includeMeta, rawEncoders, maxBigDecimalScale, NUMBER_POLICY_VALUE);
    }

    /**
     * Compiles a reusable options instance with a persistent {@link ClassValue} cache
     * for custom encoder dispatch.
     */
    public static SerializerOptions compile(
            boolean includeMeta, Map<?, ?> rawEncoders, int maxBigDecimalScale, int numberPolicy) {
        validateMaxBigDecimalScale(maxBigDecimalScale);
        validateNumberPolicy(numberPolicy);
        Map<Class<?>, IFn> validated = validateEncoders(rawEncoders);
        if (validated == null && maxBigDecimalScale == DEFAULT_MAX_BIGDECIMAL_SCALE) {
            return DEFAULT_CACHE[(numberPolicy << 1) | (includeMeta ? 1 : 0)];
        }
        return new SerializerOptions(includeMeta, validated, maxBigDecimalScale, numberPolicy, true);
    }

    /**
     * Builds an ephemeral options instance for a single ad-hoc call without creating
     * a {@link ClassValue}.
     */
    public static SerializerOptions ephemeral(boolean includeMeta, Map<?, ?> rawEncoders, int maxBigDecimalScale) {
        return ephemeral(includeMeta, rawEncoders, maxBigDecimalScale, NUMBER_POLICY_VALUE);
    }

    /**
     * Builds an ephemeral options instance for a single ad-hoc call without creating
     * a {@link ClassValue}.
     */
    public static SerializerOptions ephemeral(
            boolean includeMeta, Map<?, ?> rawEncoders, int maxBigDecimalScale, int numberPolicy) {
        validateMaxBigDecimalScale(maxBigDecimalScale);
        validateNumberPolicy(numberPolicy);
        Map<Class<?>, IFn> validated = validateEncoders(rawEncoders);
        if (validated == null && maxBigDecimalScale == DEFAULT_MAX_BIGDECIMAL_SCALE) {
            return DEFAULT_CACHE[(numberPolicy << 1) | (includeMeta ? 1 : 0)];
        }
        return new SerializerOptions(includeMeta, validated, maxBigDecimalScale, numberPolicy, false);
    }

    private static void validateMaxBigDecimalScale(int maxBigDecimalScale) {
        if (maxBigDecimalScale < 0) {
            throw new IllegalArgumentException(
                    "maxBigDecimalScale must be non-negative, got: " + maxBigDecimalScale);
        }
    }

    private static void validateNumberPolicy(int numberPolicy) {
        if (numberPolicy < NUMBER_POLICY_VALUE || numberPolicy > NUMBER_POLICY_STRICT) {
            throw new IllegalArgumentException(
                    "Unknown numberPolicy (expected 0=VALUE, 1=CLOJURE, or 2=STRICT), got: " + numberPolicy);
        }
    }

    private static boolean isStandardJdkModule(Class<?> cls) {
        Module module = cls.getModule();
        if (module == null || !module.isNamed()) {
            return false;
        }
        String moduleName = module.getName();
        return moduleName.startsWith("java.") || moduleName.startsWith("jdk.");
    }

    private static boolean isDisallowedEncoderKey(Class<?> cls) {
        if (cls.isPrimitive() || cls.isArray()) {
            return true;
        }
        if (DISALLOWED_ENCODER_KEYS.contains(cls)) {
            return true;
        }
        if (IMeta.class.isAssignableFrom(cls)
                || IRecord.class.isAssignableFrom(cls)
                || Date.class.isAssignableFrom(cls)
                || ZoneId.class.isAssignableFrom(cls)
                || Enum.class.isAssignableFrom(cls)
                || BigInteger.class.isAssignableFrom(cls)
                || BigDecimal.class.isAssignableFrom(cls)) {
            return true;
        }
        if (isStandardJdkModule(cls)
                && (Map.class.isAssignableFrom(cls)
                || List.class.isAssignableFrom(cls)
                || Set.class.isAssignableFrom(cls)
                || Map.Entry.class.isAssignableFrom(cls))) {
            return true;
        }
        String name = cls.getName();
        if ((name.startsWith("clojure.lang.") || name.startsWith("clojure.core."))
                && (Map.class.isAssignableFrom(cls)
                || Collection.class.isAssignableFrom(cls)
                || Sequential.class.isAssignableFrom(cls)
                || Map.Entry.class.isAssignableFrom(cls))) {
            return true;
        }
        return false;
    }

    private static Map<Class<?>, IFn> validateEncoders(Map<?, ?> rawEncoders) {
        if (rawEncoders == null || rawEncoders.isEmpty()) {
            return null;
        }
        HashMap<Class<?>, IFn> copy = new HashMap<>(rawEncoders.size() * 2);
        for (Map.Entry<?, ?> e : rawEncoders.entrySet()) {
            Object k = e.getKey();
            Object v = e.getValue();
            if (!(k instanceof Class)) {
                throw new IllegalArgumentException(
                        "Encoder key must be a Class, got: " + (k == null ? "null" : k.getClass().getName()));
            }
            Class<?> cls = (Class<?>) k;
            if (isDisallowedEncoderKey(cls)) {
                throw new IllegalArgumentException(
                        "Custom encoders are not allowed for built-in, IMeta, primitive, array, or broad structural type: "
                                + cls.getName());
            }
            if (!(v instanceof IFn)) {
                throw new IllegalArgumentException(
                        "Encoder value for " + cls.getName() + " must be a function, got: "
                                + (v == null ? "null" : v.getClass().getName()));
            }
            copy.put(cls, (IFn) v);
        }
        return copy;
    }

    private static ResolvedHandler forBuiltin(int kindWithFlags) {
        int kind = kindWithFlags & CanonicalSerializer.KIND_MASK;
        return (kindWithFlags & CanonicalSerializer.BIT_IMETA) != 0
                ? BUILTIN_HANDLERS_WITH_META[kind]
                : BUILTIN_HANDLERS_NO_META[kind];
    }

    /**
     * Deterministic resolution:
     * 0. Built-in / disallowed concrete types (arrays, IMeta, records, built-in scalars/values,
     *    dates, java.time, Enum, standard JDK Map/List/Set/Map.Entry and Clojure collections)
     *    always use built-in dispatch
     * 1. Exact class match in custom encoders
     * 2. Closest superclass match in custom encoders
     * 3. Most-specific matching interface (ties broken by BFS order from class & superclasses' interfaces)
     * 4. Built-in type kind
     */
    static ResolvedHandler resolve(Class<?> cls, Map<Class<?>, IFn> encoders) {
        if (isDisallowedEncoderKey(cls)) {
            return forBuiltin(CanonicalSerializer.BUILTIN_KIND.get(cls));
        }

        IFn fn = encoders.get(cls);
        if (fn != null) {
            return new ResolvedHandler(CanonicalSerializer.KIND_CUSTOM, cls.getName(), fn);
        }

        for (Class<?> sup = cls.getSuperclass(); sup != null; sup = sup.getSuperclass()) {
            fn = encoders.get(sup);
            if (fn != null) {
                return new ResolvedHandler(CanonicalSerializer.KIND_CUSTOM, sup.getName(), fn);
            }
        }

        ArrayDeque<Class<?>> queue = new ArrayDeque<>();
        HashSet<Class<?>> seen = new HashSet<>();
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Class<?> iface : c.getInterfaces()) {
                if (seen.add(iface)) {
                    queue.add(iface);
                }
            }
        }
        List<Class<?>> matched = null;
        while (!queue.isEmpty()) {
            Class<?> iface = queue.poll();
            if (encoders.containsKey(iface)) {
                if (matched == null) {
                    matched = new ArrayList<>(4);
                }
                matched.add(iface);
            }
            for (Class<?> parent : iface.getInterfaces()) {
                if (seen.add(parent)) {
                    queue.add(parent);
                }
            }
        }
        if (matched != null) {
            Class<?> best = selectMostSpecificInterface(matched);
            return new ResolvedHandler(CanonicalSerializer.KIND_CUSTOM, best.getName(), encoders.get(best));
        }

        return forBuiltin(CanonicalSerializer.BUILTIN_KIND.get(cls));
    }

    private static Class<?> selectMostSpecificInterface(List<Class<?>> matched) {
        int n = matched.size();
        for (int i = 0; i < n - 1; i++) {
            Class<?> candidate = matched.get(i);
            boolean dominated = false;
            for (int j = 0; j < n; j++) {
                if (i != j && candidate.isAssignableFrom(matched.get(j))) {
                    dominated = true;
                    break;
                }
            }
            if (!dominated) {
                return candidate;
            }
        }
        return matched.get(n - 1);
    }
}
