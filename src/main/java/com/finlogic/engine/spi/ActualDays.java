package com.finlogic.engine.spi;

import com.finlogic.engine.api.TypedValue;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.OptionalInt;
import java.util.regex.Pattern;

import static com.finlogic.engine.api.TypedValue.Type.DECIMAL;
import static com.finlogic.engine.api.TypedValue.Type.STRING;
import static com.finlogic.engine.spi.FunctionOutcome.FailureKind.INVALID_ARGUMENT;
import static com.finlogic.engine.spi.FunctionRegistration.Determinism.PURE_DETERMINISTIC;
import static com.finlogic.engine.spi.FunctionRegistration.ExecutionTrait.STATELESS;

/** Opt-in kernel registration for elapsed calendar days. */
public final class ActualDays {
    private static final int DATE_LENGTH = 10;
    private static final Pattern DATE_FORMAT = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    // Two bounded passes per date, then ordering, date difference and decimal conversion.
    // Each step is charged one minimum-sized work group (2 WU).
    private static final long WORK_UNITS = 14;

    private ActualDays() {}

    public static FunctionRegistration registration() {
        return new FunctionRegistration("ACTUAL_DAYS", List.of(STRING, STRING), DECIMAL,
                ActualDays::invoke, STATELESS, "1", WORK_UNITS, PURE_DETERMINISTIC);
    }

    private static FunctionOutcome invoke(List<TypedValue> arguments, InvocationContext context) {
        LocalDate start = parse(((TypedValue.Text) arguments.get(0)).value());
        if (start == null) return invalidArgument(0);
        LocalDate end = parse(((TypedValue.Text) arguments.get(1)).value());
        if (end == null || end.isBefore(start)) return invalidArgument(1);
        return new FunctionOutcome.Success(
                new TypedValue.Decimal(BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end))));
    }

    private static LocalDate parse(String value) {
        if (value.length() != DATE_LENGTH || !DATE_FORMAT.matcher(value).matches() || value.startsWith("0000")) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException invalidDate) {
            return null;
        }
    }

    private static FunctionOutcome invalidArgument(int index) {
        return new FunctionOutcome.Failure(INVALID_ARGUMENT, OptionalInt.of(index));
    }
}
