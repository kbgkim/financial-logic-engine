package com.finlogic.engine.internal;

import com.finlogic.engine.api.SourceSpan;
import com.finlogic.engine.api.TypedValue;
import java.math.BigDecimal;
import java.util.Objects;

import static com.finlogic.engine.api.TypedResult.ErrorCode.EVALUATION_ERROR;

/** One compile call, with one-way transitions from token evidence to plan binding. */
final class V01Issuance {
    static final String LEFT_SPELLING = "0.075";
    static final String RIGHT_SPELLING = "12";

    private enum Stage { INPUT, EVIDENCE, LITERALS, VERIFIED, BOUND, FAILED }

    static final class Identity {
        private Identity() {}
    }

    static final class Evidence {
        private final Identity identity;
        private final Lexer.Token token;
        private final int width;
        private final int scale;
        private final int format;

        private Evidence(Identity identity, Lexer.Token token, int width, int scale, int format) {
            this.identity = identity;
            this.token = token;
            this.width = width;
            this.scale = scale;
            this.format = format;
        }

        Lexer.Token token() { return token; }
        SourceSpan span() { return token.span(); }
        int width() { return width; }
        int scale() { return scale; }
        int format() { return format; }
    }

    record EvidencePair(Evidence left, Evidence right) {}
    record Literals(Ast.Literal left, Ast.Literal right) {}

    static final class Provenance {
        private final Ast.Binary division;
        private final Literals literals;
        private final EvidencePair evidence;

        private Provenance(Ast.Binary division, Literals literals, EvidencePair evidence) {
            this.division = division;
            this.literals = literals;
            this.evidence = evidence;
        }

        Ast.Binary division() { return division; }
        Literals literals() { return literals; }
        EvidencePair evidence() { return evidence; }
    }

    static final class Binding {
        private final Identity identity;
        private final Object owner;
        private final Provenance provenance;
        private final V01PolicySnapshot snapshot;
        private final byte[] issuedFingerprint;

        private Binding(Identity identity, Object owner, Provenance provenance, V01PolicySnapshot snapshot) {
            this.identity = identity;
            this.owner = owner;
            this.provenance = provenance;
            this.snapshot = snapshot;
            issuedFingerprint = snapshot.fingerprint();
        }

        Identity identity() { return identity; }
        boolean ownedBy(Object expected) { return owner == expected; }
        Provenance provenance() { return provenance; }
        V01PolicySnapshot snapshot() { return snapshot; }
    }

    static Binding validateForEvaluation(CompiledPlan plan, Object owner) {
        var binding = plan.v01Binding();
        if (binding == null || plan.schemaMetadata() != null) throw CompiledPlan.invalidPlan();
        var provenance = binding.provenance();
        var evidence = provenance == null ? null : provenance.evidence();
        if (evidence == null || evidence.left() == null || evidence.right() == null) throw missingEvidence();
        var left = evidence.left();
        var right = evidence.right();
        var division = provenance.division();
        var literals = provenance.literals();
        if (!binding.ownedBy(owner) || binding.identity() == null
                || left == right || left.identity != binding.identity() || right.identity != binding.identity()
                || division == null || division != plan.root() || literals == null
                || literals.left() == null || literals.right() == null
                || division.left() != literals.left() || division.right() != literals.right()
                || division.operator() == null || division.operator().kind() != Lexer.Kind.SLASH) {
            throw provenanceFailure();
        }
        var snapshot = binding.snapshot();
        if (snapshot == null) throw V01PolicySnapshot.policyFailure("Missing V01 policy snapshot");
        snapshot.checkForEvaluation(binding.issuedFingerprint);
        if (left.format() != snapshot.evidenceFormat() || right.format() != snapshot.evidenceFormat()) {
            throw new ExpressionFailure(EVALUATION_ERROR, null, "Unsupported V01 evidence format");
        }
        // Issuance already verified the values. Evaluation checks their immutable links
        // and the format-specific metadata before any decimal work.
        if (!left.span().equals(literals.left().span()) || !right.span().equals(literals.right().span())
                || !(literals.left().value() instanceof TypedValue.Decimal)
                || !(literals.right().value() instanceof TypedValue.Decimal)
                || !LEFT_SPELLING.equals(left.token().text()) || !RIGHT_SPELLING.equals(right.token().text())
                || left.width() != 2 || right.width() != 2 || left.scale() != 3 || right.scale() != 0
                || !new SourceSpan(left.span().start(), right.span().end()).equals(division.span())) {
            throw provenanceFailure();
        }
        return binding;
    }

    private final Identity identity = new Identity();
    private final Object owner;
    private final String source;
    private final V01PolicySnapshot snapshot;
    private Stage stage = Stage.INPUT;
    private EvidencePair evidence;
    private Lexer.Token slash;
    private Literals literals;
    private Provenance provenance;

    V01Issuance(Object owner, String source) {
        this(owner, source, V01PolicySnapshot.reference());
    }

    V01Issuance(Object owner, String source, V01PolicySnapshot snapshot) {
        this.owner = Objects.requireNonNull(owner);
        this.source = Objects.requireNonNull(source);
        if (snapshot == null) throw V01PolicySnapshot.policyFailure("Missing V01 policy snapshot");
        this.snapshot = snapshot;
    }

    V01PolicySnapshot snapshot() { return snapshot; }

    synchronized EvidencePair issueEvidence(Lexer.Token left, Lexer.Token operator, Lexer.Token right) {
        begin(Stage.INPUT);
        if (left == null || right == null) throw missingEvidence();
        var leftEvidence = inspect(left, LEFT_SPELLING);
        var rightEvidence = inspect(right, RIGHT_SPELLING);
        if (!sourceToken(operator, Lexer.Kind.SLASH, "/") || left.span().end() > operator.span().start()
                || operator.span().end() > right.span().start()) {
            throw provenanceFailure();
        }
        slash = operator;
        evidence = new EvidencePair(leftEvidence, rightEvidence);
        stage = Stage.EVIDENCE;
        return evidence;
    }

    synchronized Literals materialize(EvidencePair supplied) {
        begin(Stage.EVIDENCE);
        if (supplied == null || supplied.left() == null || supplied.right() == null) throw missingEvidence();
        if (supplied != evidence) throw provenanceFailure();
        literals = new Literals(decimalLiteral(evidence.left()), decimalLiteral(evidence.right()));
        stage = Stage.LITERALS;
        return literals;
    }

    synchronized Provenance verify(Ast root, Evidence left, Evidence right) {
        begin(Stage.LITERALS);
        if (left == null || right == null) throw missingEvidence();
        if (left == right || left != evidence.left() || right != evidence.right()
                || left.identity != identity || right.identity != identity
                || !(root instanceof Ast.Binary division) || division.operator() != slash
                || division.left() != literals.left() || division.right() != literals.right()
                || !new SourceSpan(left.span().start(), right.span().end()).equals(division.span())) {
            throw provenanceFailure();
        }
        if (left.format() != V01PolicySnapshot.EVIDENCE_FORMAT || right.format() != V01PolicySnapshot.EVIDENCE_FORMAT) {
            throw new ExpressionFailure(EVALUATION_ERROR, null, "Unsupported V01 evidence format");
        }
        checkLiteral(left, literals.left());
        checkLiteral(right, literals.right());
        provenance = new Provenance(division, literals, evidence);
        stage = Stage.VERIFIED;
        return provenance;
    }

    synchronized Binding claim(Object expectedOwner, Provenance verified, V01PolicySnapshot expectedSnapshot) {
        begin(Stage.VERIFIED);
        if (verified != provenance || owner != expectedOwner) throw provenanceFailure();
        if (snapshot != expectedSnapshot) throw V01PolicySnapshot.policyFailure("V01 snapshot issuance mismatch");
        var binding = new Binding(identity, owner, provenance, snapshot);
        stage = Stage.BOUND;
        return binding;
    }

    private void begin(Stage expected) {
        if (stage != expected) throw provenanceFailure();
        // A failure aborts the entire issuance before the next stage can be entered.
        stage = Stage.FAILED;
    }

    private Evidence inspect(Lexer.Token token, String spelling) {
        if (!sourceToken(token, Lexer.Kind.DECIMAL, spelling)) throw provenanceFailure();
        int width = 0;
        int scale = 0;
        boolean fraction = false;
        for (int i = 0; i < token.text().length(); i++) {
            char ch = token.text().charAt(i);
            if (ch == '.') {
                fraction = true;
                continue;
            }
            if (fraction) scale++;
            if (ch != '0' || width > 0) width++;
        }
        var limits = snapshot.limits();
        if (width == 0 || width > limits.maxInputPrecision() || scale > limits.maxInputAbsScale()
                || token.text().length() > limits.maxLiteralLength()) {
            throw provenanceFailure();
        }
        return new Evidence(identity, token, width, scale, snapshot.evidenceFormat());
    }

    private boolean sourceToken(Lexer.Token token, Lexer.Kind kind, String spelling) {
        return token != null && token.kind() == kind && spelling.equals(token.text()) && token.span() != null
                && token.span().end() - token.span().start() == spelling.length()
                && source.startsWith(spelling, token.span().start());
    }

    private static Ast.Literal decimalLiteral(Evidence evidence) {
        return new Ast.Literal(new TypedValue.Decimal(new BigDecimal(evidence.token().text())), evidence.span());
    }

    private static void checkLiteral(Evidence evidence, Ast.Literal literal) {
        // Coefficient width is known from the token and the only constructor above uses that same text.
        if (!evidence.span().equals(literal.span()) || !(literal.value() instanceof TypedValue.Decimal value)
                || value.value().scale() != evidence.scale()) {
            throw provenanceFailure();
        }
    }

    private static ExpressionFailure missingEvidence() {
        return new ExpressionFailure(EVALUATION_ERROR, null, "Missing V01 literal evidence");
    }

    private static ExpressionFailure provenanceFailure() {
        return new ExpressionFailure(EVALUATION_ERROR, null, "V01 division provenance or issuance mismatch");
    }
}
