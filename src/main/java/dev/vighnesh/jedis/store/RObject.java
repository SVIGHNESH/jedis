package dev.vighnesh.jedis.store;

/**
 * A stored value. Sealed so command code can exhaustively switch on types;
 * future data types (lists, hashes) are added as new permitted records.
 */
public sealed interface RObject permits RObject.StringValue {
    /** The name TYPE reports for this value. */
    String typeName();

    record StringValue(byte[] bytes) implements RObject {
        @Override
        public String typeName() {
            return "string";
        }
    }
}
