package com.finops.reconciliation.parser;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.ledger.entity.PaymentMethod;
import com.finops.reconciliation.dto.SettlementCsvRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StandardSettlementParserTest {

    private static final String CANONICAL_HEADER =
            "client_code,company_name,billing_email,credit_limit,invoice_number,invoice_date,due_date,"
                    + "total_amount,sku_code,description,quantity,unit_price,tax_rate,"
                    + "transaction_ref,amount_paid,payment_method,settled_at";

    private StandardSettlementParser parser;

    @BeforeEach
    void setUp() {
        parser = new StandardSettlementParser();
    }

    @Test
    @DisplayName("Should recognize canonical 17-column and legacy 16-column headers (including UTF-8 BOM)")
    void shouldRecognizeSupportedHeaders() {
        assertThat(parser.formatName()).isEqualTo("STANDARD_SETTLEMENT_V1");
        assertThat(parser.supportsHeader(CANONICAL_HEADER)).isTrue();
        assertThat(parser.supportsHeader("\uFEFF" + CANONICAL_HEADER.toUpperCase())).isTrue();
        assertThat(parser.supportsHeader(
                "client_code,company_name,billing_email,invoice_number,invoice_date,due_date,"
                        + "total_amount,sku_code,description,quantity,unit_price,tax_rate,"
                        + "transaction_ref,amount_paid,payment_method,settled_at"))
                .isTrue();
        assertThat(parser.supportsHeader("wrong,header")).isFalse();
        assertThat(parser.supportsHeader(null)).isFalse();
    }

    @Test
    @DisplayName("Should map a valid 17-column CSV line with quoted fields and escaped quotes to SettlementCsvRow")
    void shouldParseValid17ColumnCsvLine() {
        String csvLine = "CLI-001,\"Acme, Inc.\",ap@acme.com,100000.00,INV-2026-001,2026-11-01,2026-12-01,"
                + "1180.00,SKU-CLOUD-1,\"Cloud \"\"Enterprise\"\" Suite\",2,500.00,18.00,"
                + "UTR-998877,1180.00,wire,2026-11-15T10:30:00Z";

        SettlementCsvRow row = parser.parse(2, csvLine);

        assertThat(row.rowNumber()).isEqualTo(2);
        assertThat(row.rawCsvLine()).isEqualTo(csvLine);
        assertThat(row.clientCode()).isEqualTo("CLI-001");
        assertThat(row.companyName()).isEqualTo("Acme, Inc.");
        assertThat(row.billingEmail()).isEqualTo("ap@acme.com");
        assertThat(row.creditLimit()).isEqualByComparingTo(new BigDecimal("100000.00"));
        assertThat(row.invoiceNumber()).isEqualTo("INV-2026-001");
        assertThat(row.invoiceDate()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(row.dueDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(row.totalAmount()).isEqualByComparingTo(new BigDecimal("1180.00"));
        assertThat(row.skuCode()).isEqualTo("SKU-CLOUD-1");
        assertThat(row.description()).isEqualTo("Cloud \"Enterprise\" Suite");
        assertThat(row.quantity()).isEqualTo(2);
        assertThat(row.unitPrice()).isEqualByComparingTo(new BigDecimal("500.00"));
        assertThat(row.taxRate()).isEqualByComparingTo(new BigDecimal("18.00"));
        assertThat(row.transactionRef()).isEqualTo("UTR-998877");
        assertThat(row.amountPaid()).isEqualByComparingTo(new BigDecimal("1180.00"));
        assertThat(row.paymentMethod()).isEqualTo(PaymentMethod.WIRE);
        assertThat(row.settledAt()).isEqualTo(Instant.parse("2026-11-15T10:30:00Z"));
    }

    @Test
    @DisplayName("Should parse 16-column line (without credit_limit) and blank optional fields")
    void shouldParse16ColumnLineWithOptionalDescriptionAndOffsetTimestamp() {
        String csvLine = "CLI-002,Beta Corp,billing@beta.io,INV-2026-002,2026-11-05,2026-12-05,"
                + "500.00,SKU-01,,1,500.00,0.00,NEFT-12345,250.00,NEFT,2026-11-20T16:00:00+05:30";

        SettlementCsvRow row = parser.parse(3, csvLine);

        assertThat(row.creditLimit()).isNull();
        assertThat(row.description()).isNull();
        assertThat(row.paymentMethod()).isEqualTo(PaymentMethod.NEFT);
        assertThat(row.settledAt()).isEqualTo(Instant.parse("2026-11-20T10:30:00Z"));
    }

    @Test
    @DisplayName("Should reject malformed column counts, unterminated quotes, and invalid typed fields")
    void shouldRejectMalformedAndInvalidRows() {
        assertThatThrownBy(() -> parser.parse(0, "a,b,c"))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting("errorCode").isEqualTo(StandardSettlementParser.ERROR_MALFORMED_CSV_ROW);

        assertThatThrownBy(() -> parser.parse(2, "   "))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting("errorCode").isEqualTo(StandardSettlementParser.ERROR_MALFORMED_CSV_ROW);

        assertThatThrownBy(() -> parser.parse(2, "CLI-001,\"unterminated"))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting("errorCode").isEqualTo(StandardSettlementParser.ERROR_MALFORMED_CSV_ROW);

        assertThatThrownBy(() -> parser.parse(2, "only,three,columns"))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting("errorCode").isEqualTo(StandardSettlementParser.ERROR_MALFORMED_CSV_ROW);

        String invalidAmountRow = "CLI-001,Acme,ap@acme.com,,INV-1,2026-11-01,2026-12-01,"
                + "NOT_A_NUMBER,SKU-1,Desc,1,100.00,18.00,UTR-1,100.00,ACH,2026-11-15T10:30:00Z";
        assertThatThrownBy(() -> parser.parse(2, invalidAmountRow))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting("errorCode").isEqualTo(StandardSettlementParser.ERROR_INVALID_MONETARY_VALUE);

        String invalidPaymentMethodRow = "CLI-001,Acme,ap@acme.com,,INV-1,2026-11-01,2026-12-01,"
                + "100.00,SKU-1,Desc,1,100.00,18.00,UTR-1,100.00,CRYPTO,2026-11-15T10:30:00Z";
        assertThatThrownBy(() -> parser.parse(2, invalidPaymentMethodRow))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting("errorCode").isEqualTo(StandardSettlementParser.ERROR_INVALID_PAYMENT_METHOD);

        String invalidDateRow = "CLI-001,Acme,ap@acme.com,,INV-1,2026-99-01,2026-12-01,"
                + "100.00,SKU-1,Desc,1,100.00,18.00,UTR-1,100.00,CARD,2026-11-15T10:30:00Z";
        assertThatThrownBy(() -> parser.parse(2, invalidDateRow))
                .isInstanceOf(BusinessRuleViolationException.class)
                .extracting("errorCode").isEqualTo(StandardSettlementParser.ERROR_INVALID_DATE_VALUE);
    }
}
