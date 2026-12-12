package equibytes;

final class WireTags {
    static final int TAG_NIL = 0x00;
    static final int TAG_FALSE = 0x01;
    static final int TAG_TRUE = 0x02;
    static final int TAG_INT = 0x03;
    static final int TAG_RATIO = 0x04;
    static final int TAG_POS_INF = 0x05;
    static final int TAG_NEG_INF = 0x06;
    static final int TAG_NAN = 0x07;
    static final int TAG_CHAR = 0x08;
    static final int TAG_STRING = 0x09;
    static final int TAG_KEYWORD = 0x0A;
    static final int TAG_SYMBOL = 0x0B;
    static final int TAG_SEQ = 0x0C;
    static final int TAG_SET = 0x0D;
    static final int TAG_MAP = 0x0E;
    static final int TAG_RECORD = 0x0F;
    static final int TAG_META = 0x10;
    static final int TAG_UUID = 0x11;
    static final int TAG_DATE = 0x12;
    static final int TAG_INSTANT = 0x13;
    static final int TAG_LOCAL_DATE = 0x14;
    static final int TAG_LOCAL_TIME = 0x15;
    static final int TAG_LOCAL_DATE_TIME = 0x16;
    static final int TAG_OFFSET_DATE_TIME = 0x17;
    static final int TAG_OFFSET_TIME = 0x18;
    static final int TAG_ZONED_DATE_TIME = 0x19;
    static final int TAG_ZONE_ID = 0x1A;
    static final int TAG_DURATION = 0x1B;
    static final int TAG_PERIOD = 0x1C;
    static final int TAG_YEAR = 0x1D;
    static final int TAG_YEAR_MONTH = 0x1E;
    static final int TAG_MONTH_DAY = 0x1F;
    static final int TAG_ENUM = 0x20;
    static final int TAG_PATTERN = 0x21;
    static final int TAG_URI = 0x22;
    static final int TAG_CLASS = 0x23;
    static final int TAG_VAR = 0x24;
    static final int TAG_TAGGED_LITERAL = 0x25;
    static final int TAG_READER_CONDITIONAL = 0x26;
    static final int TAG_BYTE_ARRAY = 0x27;
    static final int TAG_BOOLEAN_ARRAY = 0x28;
    static final int TAG_SHORT_ARRAY = 0x29;
    static final int TAG_CHAR_ARRAY = 0x2A;
    static final int TAG_INT_ARRAY = 0x2B;
    static final int TAG_LONG_ARRAY = 0x2C;
    static final int TAG_FLOAT_ARRAY = 0x2D;
    static final int TAG_DOUBLE_ARRAY = 0x2E;
    static final int TAG_OBJECT_ARRAY = 0x2F;
    static final int TAG_CUSTOM = 0x30;
    static final int TAG_VAR_QUALIFIED_NS = 0x31;
    static final int END_MARKER = 0xFF;

    private WireTags() {}
}
