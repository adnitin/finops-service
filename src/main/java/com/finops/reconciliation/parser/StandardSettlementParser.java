package com.finops.reconciliation.parser;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.ledger.entity.PaymentMethod;
import com.finops.reconciliation.dto.SettlementCsvRow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Default {@link CsvFormatParser} implementation mapping {@code settlement_export.csv} lines
 * into {@link SettlementCsvRow} records with RFC 4180 quote handling and structured validation errors.
 */
@Slf4j
@Component
public class StandardSettlementParser implements CsvFormatParser {

    public static final String FORMAT_NAME = "STANDARD_SETTLEMENT_V1";

    public static final String ERROR_MALFORMED_CSV_ROW = "MALFORMED_CSV_ROW";
    public static final String ERROR_MISSING_REQUIRED_FIELD = "MISSING_REQUIRED_FIELD";
    public static final String ERROR_INVALID_MONETARY_VALUE = "INVALID_MONETARY_VALUE";
    public static final String ERROR_INVALID_DATE_VALUE = "INVALID_DATE_VALUE";
    public static final String ERROR_INVALID_QUANTITY = "INVALID_QUANTITY";
    public static final String ERROR_INVALID_PAYMENT_METHOD = "INVALID_PAYMENT_METHOD";

    private static final List<String> CANONICAL_HEADERS = List.of(
            "client_code",
            "company_name",
            "billing_email",
            "credit_limit",
            "invoice_number",
            "invoice_date",
            "due_date",
            "total_amount",
            "sku_code",
            "description",
            "quantity",
            "unit_price",
            "tax_rate",
            "transaction_ref",
            "amount_paid",
            "payment_method",
            "settled_at"
    );

    private static final List<String> LEGACY_16_COL_HEADERS = List.of(
            "client_code",
            "company_name",
            "billing_email",
            "invoice_number",
            "invoice_date",
            "due_date",
            "total_amount",
            "sku_code",
            "description",
            "quantity",
            "unit_price",
            "tax_rate",
            "transaction_ref",
            "amount_paid",
            "payment_method",
            "settled_at"
    );

    @Override
    public String formatName() {
        return FORMAT_NAME;
    }

    @Override
    public List<String> expectedHeaders() {
        return CANONICAL_HEADERS;
    }

    @Override
    public boolean supportsHeader(String headerLine) {
        if (headerLine == null || headerLine.isBlank()) {
            return false;
        }
        List<String> columns = splitCsvLine(stripUtf8Bom(headerLine)).stream()
                .map(col -> col.toLowerCase(Locale.ROOT))
                .toList();
        boolean supported = CANONICAL_HEADERS.equals(columns) || LEGACY_16_COL_HEADERS.equals(columns);
        log.debug("Checked settlement CSV header support -> {} (columnCount={})", supported, columns.size());
        return supported;
    }

    @Override
    public SettlementCsvRow parse(int rowNumber, String csvLine) {
        if (rowNumber <= 0) {
            throw new BusinessRuleViolationException(
                    ERROR_MALFORMED_CSV_ROW,
                    "Row number must be positive, got: " + rowNumber
            );
        }
        if (csvLine == null || csvLine.isBlank()) {
            log.warn("Rejected blank CSV line at rowNumber={}", rowNumber);
            throw new BusinessRuleViolationException(
                    ERROR_MALFORMED_CSV_ROW,
                    "CSV line at row " + rowNumber + " must not be blank."
            );
        }

        List<String> fields = splitCsvLine(csvLine);
        int fieldCount = fields.size();
        if (fieldCount != CANONICAL_HEADERS.size() && fieldCount != LEGACY_16_COL_HEADERS.size()) {
            log.warn("Rejected CSV row={} due to unexpected column count={} (expected 16 or 17)",
                    rowNumber, fieldCount);
            throw new BusinessRuleViolationException(
                    ERROR_MALFORMED_CSV_ROW,
                    "Row " + rowNumber + " has " + fieldCount + " columns; expected 16 or 17 columns."
            );
        }

        boolean hasCreditLimit = (fieldCount == CANONICAL_HEADERS.size());
        int idx = 0;

        String clientCode = requireText(fields.get(idx++), "client_code", rowNumber);
        String companyName = requireText(fields.get(idx++), "company_name", rowNumber);
        String billingEmail = requireText(fields.get(idx++), "billing_email", rowNumber);
        BigDecimal creditLimit = hasCreditLimit
                ? parseOptionalDecimal(fields.get(idx++), "credit_limit", rowNumber)
                : null;

        String invoiceNumber = requireText(fields.get(idx++), "invoice_number", rowNumber);
        LocalDate invoiceDate = parseDate(fields.get(idx++), "invoice_date", rowNumber);
        LocalDate dueDate = parseDate(fields.get(idx++), "due_date", rowNumber);
        BigDecimal totalAmount = parseRequiredDecimal(fields.get(idx++), "total_amount", rowNumber);

        String skuCode = requireText(fields.get(idx++), "sku_code", rowNumber);
        String description = blankToNull(fields.get(idx++));
        Integer quantity = parseQuantity(fields.get(idx++), rowNumber);
        BigDecimal unitPrice = parseRequiredDecimal(fields.get(idx++), "unit_price", rowNumber);
        BigDecimal taxRate = parseRequiredDecimal(fields.get(idx++), "tax_rate", rowNumber);

        String transactionRef = requireText(fields.get(idx++), "transaction_ref", rowNumber);
        BigDecimal amountPaid = parseRequiredDecimal(fields.get(idx++), "amount_paid", rowNumber);
        PaymentMethod paymentMethod = parsePaymentMethod(fields.get(idx++), rowNumber);
        Instant settledAt = parseTimestamp(fields.get(idx), "settled_at", rowNumber);

        log.debug("Parsed settlement CSV row={} (invoiceNumber={}, transactionRef={}, amountPaid={})",
                rowNumber, invoiceNumber, transactionRef, amountPaid);

        return new SettlementCsvRow(
                rowNumber,
                csvLine,
                clientCode,
                companyName,
                billingEmail,
                creditLimit,
                invoiceNumber,
                invoiceDate,
                dueDate,
                totalAmount,
                skuCode,
                description,
                quantity,
                unitPrice,
                taxRate,
                transactionRef,
                amountPaid,
                paymentMethod,
                settledAt
        );
    }

    private List<String> splitCsvLine(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                tokens.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }

        if (inQuotes) {
            throw new BusinessRuleViolationException(
                    ERROR_MALFORMED_CSV_ROW,
                    "Unterminated quoted field in CSV line."
            );
        }

        tokens.add(current.toString().trim());
        return tokens;
    }

    private String requireText(String raw, String fieldName, int rowNumber) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessRuleViolationException(
                    ERROR_MISSING_REQUIRED_FIELD,
                    "Row " + rowNumber + " missing required field '" + fieldName + "'."
            );
        }
        return raw.trim();
    }

    private String blankToNull(String raw) {
        return (raw == null || raw.isBlank()) ? null : raw.trim();
    }

    private BigDecimal parseRequiredDecimal(String raw, String fieldName, int rowNumber) {
        String value = requireText(raw, fieldName, rowNumber);
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            throw new BusinessRuleViolationException(
                    ERROR_INVALID_MONETARY_VALUE,
                    "Row " + rowNumber + " has invalid numeric value '" + value + "' for '" + fieldName + "'.",
                    e
            );
        }
    }

    private BigDecimal parseOptionalDecimal(String raw, String fieldName, int rowNumber) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(raw.trim());
        } catch (NumberFormatException e) {
            throw new BusinessRuleViolationException(
                    ERROR_INVALID_MONETARY_VALUE,
                    "Row " + rowNumber + " has invalid numeric value '" + raw + "' for '" + fieldName + "'.",
                    e
            );
        }
    }

    private Integer parseQuantity(String raw, int rowNumber) {
        String value = requireText(raw, "quantity", rowNumber);
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException e) {
            throw new BusinessRuleViolationException(
                    ERROR_INVALID_QUANTITY,
                    "Row " + rowNumber + " has invalid integer quantity '" + value + "'.",
                    e
            );
        }
    }

    private LocalDate parseDate(String raw, String fieldName, int rowNumber) {
        String value = requireText(raw, fieldName, rowNumber);
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new BusinessRuleViolationException(
                    ERROR_INVALID_DATE_VALUE,
                    "Row " + rowNumber + " has invalid ISO date '" + value + "' for '" + fieldName + "'.",
                    e
            );
        }
    }

    private Instant parseTimestamp(String raw, String fieldName, int rowNumber) {
        String value = requireText(raw, fieldName, rowNumber);
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException ignoredOffset) {
                try {
                    return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC);
                } catch (DateTimeParseException e) {
                    throw new BusinessRuleViolationException(
                            ERROR_INVALID_DATE_VALUE,
                            "Row " + rowNumber + " has invalid timestamp '" + value + "' for '" + fieldName + "'.",
                            e
                    );
                }
            }
        }
    }

    private PaymentMethod parsePaymentMethod(String raw, int rowNumber) {
        String value = requireText(raw, "payment_method", rowNumber).toUpperCase(Locale.ROOT);
        try {
            return PaymentMethod.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleViolationException(
                    ERROR_INVALID_PAYMENT_METHOD,
                    "Row " + rowNumber + " has unsupported payment_method '" + raw + "'.",
                    e
            );
        }
    }

    private String stripUtf8Bom(String line) {
        return (!line.isEmpty() && line.charAt(0) == '\uFEFF') ? line.substring(1) : line;
    }
}
