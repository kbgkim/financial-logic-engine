package com.finlogic.engine.internal;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

import static com.finlogic.engine.api.TypedResult.ErrorCode.EVALUATION_ERROR;

/** The fixed §42 policy and its canonical representation. */
final class V01PolicySnapshot {
    private static final byte[] DOMAIN = "FINLOGIC/V01-POLICY-SNAPSHOT\0".getBytes(StandardCharsets.US_ASCII);
    private static final int FORMAT = 1;
    private static final int SHA_256 = 1;
    private static final int HEADER_LENGTH = DOMAIN.length + 2 * Short.BYTES + Integer.BYTES;
    private static final int MAX_PAYLOAD_LENGTH = 200;
    private static final int MANAGED_PROFILE = 2;
    private static final int EXACT_ONLY = 1;
    private static final int NO_ROUNDING = 0;
    private static final int GUARD_VERSION = 1;
    private static final int WU = 1;
    private static final String ESTIMATOR = "EXACT_ONLY_V01";
    private static final int ESTIMATOR_VERSION = 1;
    static final int EVIDENCE_FORMAT = 1;

    record Limits(int maxLiteralLength, int maxInputPrecision, int maxInputAbsScale,
                  int maxResultPrecision, int maxResultAbsScale, long maxIntermediateDigits,
                  long singleCostCap, long evaluationBudget) {}

    private static final Limits LIMITS = new Limits(1024, 256, 1000, 512, 2000, 4096, 100_000, 1_000_000);
    private static final byte[] POLICY_ID = "exact-only-v01".getBytes(StandardCharsets.US_ASCII);
    private static final int REVISION = 1;
    private static final byte[] REFERENCE_DEFINITION = encodeDefinition(LIMITS);
    private static final byte[] REFERENCE_FINGERPRINT = HexFormat.of().parseHex(
            "e0062bab3c14b4a12a5a3859d069e0f13679eaaf797cc34852fda16a941d7e06");

    private final byte[] frame;
    private final byte[] fingerprint;
    private final int evidenceFormat;

    private V01PolicySnapshot(byte[] frame, byte[] fingerprint, int evidenceFormat) {
        this.frame = frame;
        this.fingerprint = fingerprint;
        this.evidenceFormat = evidenceFormat;
    }

    static V01PolicySnapshot reference() {
        return verify(encode(LIMITS, ESTIMATOR, ESTIMATOR_VERSION, EVIDENCE_FORMAT), REFERENCE_FINGERPRINT);
    }

    Limits limits() { return LIMITS; }
    int evidenceFormat() { return evidenceFormat; }
    byte[] canonicalFrame() { return frame.clone(); }
    byte[] fingerprint() { return fingerprint.clone(); }

    void checkForEvaluation(byte[] issuedFingerprint) {
        if (issuedFingerprint == null || !MessageDigest.isEqual(fingerprint, issuedFingerprint)) {
            throw policyFailure("V01 policy issuance fingerprint mismatch");
        }
        if (verify(frame, issuedFingerprint).evidenceFormat() != evidenceFormat) {
            throw policyFailure("V01 snapshot representation mismatch");
        }
    }

    static byte[] encode(Limits limits, String estimatorId, int estimatorVersion, int evidenceFormat) {
        if (limits == null || !validEstimatorId(estimatorId)
                || estimatorVersion < 1 || estimatorVersion > 0xffff
                || evidenceFormat < 1 || evidenceFormat > 0xffff) {
            throw policyFailure("Invalid V01 policy field");
        }
        byte[] definition = encodeDefinition(limits);
        byte[] estimator = estimatorId.getBytes(StandardCharsets.US_ASCII);
        int payloadLength = definition.length + 1 + estimator.length + 2 * Short.BYTES;
        return ByteBuffer.allocate(HEADER_LENGTH + payloadLength)
                .put(DOMAIN).putShort((short) FORMAT).putShort((short) SHA_256).putInt(payloadLength)
                .put(definition).put((byte) estimator.length).put(estimator)
                .putShort((short) estimatorVersion).putShort((short) evidenceFormat).array();
    }

    private static byte[] encodeDefinition(Limits limits) {
        if (limits.maxLiteralLength() <= 0 || limits.maxInputPrecision() <= 0 || limits.maxInputAbsScale() < 0
                || limits.maxResultPrecision() <= 0 || limits.maxResultAbsScale() < 0
                || limits.maxIntermediateDigits() <= 0 || limits.singleCostCap() <= 0
                || limits.evaluationBudget() <= 0) {
            throw policyFailure("Invalid V01 policy limits");
        }
        return ByteBuffer.allocate(1 + POLICY_ID.length + 8 * Integer.BYTES + 5 + 3 * Long.BYTES)
                .put((byte) POLICY_ID.length).put(POLICY_ID).putInt(REVISION)
                .put((byte) MANAGED_PROFILE).put((byte) EXACT_ONLY)
                .put((byte) NO_ROUNDING).put((byte) NO_ROUNDING).put((byte) NO_ROUNDING)
                .putInt(GUARD_VERSION).putInt(WU)
                .putInt(limits.maxLiteralLength()).putInt(limits.maxInputPrecision()).putInt(limits.maxInputAbsScale())
                .putInt(limits.maxResultPrecision()).putInt(limits.maxResultAbsScale())
                .putLong(limits.maxIntermediateDigits()).putLong(limits.singleCostCap())
                .putLong(limits.evaluationBudget()).array();
    }

    static V01PolicySnapshot verify(byte[] bytes, byte[] expectedFingerprint) {
        if (bytes == null || bytes.length < HEADER_LENGTH) throw policyFailure("Missing V01 policy header");
        if (bytes.length > HEADER_LENGTH + MAX_PAYLOAD_LENGTH) throw policyFailure("Invalid V01 payload length");
        byte[] frame = bytes.clone();
        var input = ByteBuffer.wrap(frame);
        for (byte expected : DOMAIN) {
            if (input.get() != expected) throw policyFailure("Invalid V01 policy domain");
        }
        if (input.getShort() != FORMAT) throw policyFailure("Unsupported V01 snapshot format");
        if (input.getShort() != SHA_256) throw policyFailure("Unsupported V01 hash algorithm");
        if (input.getInt() != input.remaining()) throw policyFailure("Invalid V01 payload length");

        // The official catalog admits exactly one definition. An exact byte match also
        // checks required fields, field order, and the absence of fallback payload.
        int definitionEnd = HEADER_LENGTH + REFERENCE_DEFINITION.length;
        if (input.remaining() <= REFERENCE_DEFINITION.length
                || !Arrays.equals(frame, HEADER_LENGTH, definitionEnd,
                        REFERENCE_DEFINITION, 0, REFERENCE_DEFINITION.length)) {
            throw policyFailure("V01 policy definition mismatch");
        }
        input.position(definitionEnd);
        int idLength = Byte.toUnsignedInt(input.get());
        if (idLength < 1 || idLength > 64 || input.remaining() != idLength + 2 * Short.BYTES) {
            throw policyFailure("Invalid V01 estimator fields");
        }
        String estimator = new String(frame, input.position(), idLength, StandardCharsets.US_ASCII);
        if (!validEstimatorId(estimator)) throw policyFailure("Invalid V01 estimator identifier");
        input.position(input.position() + idLength);
        byte[] digest = sha256(frame);
        if (expectedFingerprint == null || !MessageDigest.isEqual(digest, expectedFingerprint)) {
            throw policyFailure("V01 policy fingerprint mismatch");
        }
        if (!ESTIMATOR.equals(estimator) || Short.toUnsignedInt(input.getShort()) != ESTIMATOR_VERSION) {
            throw new ExpressionFailure(EVALUATION_ERROR, null, "Unsupported V01 estimator");
        }
        int evidenceFormat = Short.toUnsignedInt(input.getShort());
        if (evidenceFormat != EVIDENCE_FORMAT) {
            throw new ExpressionFailure(EVALUATION_ERROR, null, "Unsupported V01 evidence format");
        }
        return new V01PolicySnapshot(frame, digest, evidenceFormat);
    }

    static byte[] sha256(byte[] frame) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(frame);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    private static boolean validEstimatorId(String value) {
        return value != null && value.matches("[A-Z][A-Z0-9_]{0,63}");
    }

    static ExpressionFailure policyFailure(String message) {
        return new ExpressionFailure(EVALUATION_ERROR, null, message);
    }
}
