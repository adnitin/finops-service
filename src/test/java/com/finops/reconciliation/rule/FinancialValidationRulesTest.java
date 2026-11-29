package com.finops.reconciliation.rule;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.ledger.entity.Invoice;
import com.finops.ledger.entity.InvoiceStatus;
import com.finops.ledger.entity.PaymentMethod;
import com.finops.reconciliation.dto.SettlementCsvRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FinancialValidationRulesTest {

    private final MonetaryValueRule monetaryValueRule = new MonetaryValueRule();
    private final InvoiceDateRule invoiceDateRule = new InvoiceDateRule();
    private final OverpaymentRule overpaymentRule = new OverpaymentRule();

    private SettlementCsvRow buildRow(
            BigDecimal creditLimit,
            LocalDate invoiceDate,
            LocalDate dueDate,
            BigDecimal totalAmount,
            Integer quantity,
            BigDecimal unitPrice,
            BigDecimal taxRate,
            BigDecimal amountPaid) {
        return new SettlementCsvRow(
                2,
                "raw-line",
                "CLI-001",
                "Acme Corp",
                "ap@acme.com",
                creditLimit,
                "INV-2026-001",
                invoiceDate,
                dueDate,
                totalAmount,
                "SKU-001",
                "Enterprise Plan",
                quantity,
                unitPrice,
                taxRate,
                "UTR-1001",
                amountPaid,
                PaymentMethod.WIRE,
                Instant.parse("2026-11-29T08:00:00Z")
        );
    }

    private SettlementCsvRow validRow() {
        return buildRow(
                new BigDecimal("50000.00"),
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 12, 1),
                new BigDecimal("1000.00"),
                2,
                new BigDecimal("500.00"),
                new BigDecimal("18.00"),
                new BigDecimal("400.00")
        );
    }

    @Nested
    @DisplayName("MonetaryValueRule Tests")
    class MonetaryValueRuleTests {

        @Test
        @DisplayName("Should pass for valid non-negative prices/taxes and positive amountPaid/quantity")
        void shouldPassValidMonetaryValues() {
            assertThatNoException().isThrownBy(() -> monetaryValueRule.validate(validRow()));
        }

        @Test
        @DisplayName("Should reject zero or negative amountPaid with INVALID_MONETARY_VALUE")
        void shouldRejectNonPositiveAmountPaid() {
            SettlementCsvRow zeroPaid = buildRow(
                    null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                    new BigDecimal("100.00"), 1, new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO);
            SettlementCsvRow negativePaid = buildRow(
                    null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                    new BigDecimal("100.00"), 1, new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("-5.00"));

            assertThatThrownBy(() -> monetaryValueRule.validate(zeroPaid))
                    .isInstanceOf(BusinessRuleViolationException.class)
                    .extracting("errorCode").isEqualTo(MonetaryValueRule.ERROR_CODE);
            assertThatThrownBy(() -> monetaryValueRule.validate(negativePaid))
                    .isInstanceOf(BusinessRuleViolationException.class)
                    .extracting("errorCode").isEqualTo(MonetaryValueRule.ERROR_CODE);
        }

        @Test
        @DisplayName("Should reject negative unitPrice, taxRate, totalAmount, creditLimit, or non-positive quantity")
        void shouldRejectNegativeFieldsOrZeroQuantity() {
            SettlementCsvRow negativeUnitPrice = buildRow(
                    null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                    new BigDecimal("100.00"), 1, new BigDecimal("-1.00"), BigDecimal.ZERO, new BigDecimal("50.00"));
            SettlementCsvRow negativeTaxRate = buildRow(
                    null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                    new BigDecimal("100.00"), 1, new BigDecimal("100.00"), new BigDecimal("-2.00"), new BigDecimal("50.00"));
            SettlementCsvRow negativeTotal = buildRow(
                    null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                    new BigDecimal("-100.00"), 1, new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("50.00"));
            SettlementCsvRow negativeCreditLimit = buildRow(
                    new BigDecimal("-10.00"), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                    new BigDecimal("100.00"), 1, new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("50.00"));
            SettlementCsvRow zeroQuantity = buildRow(
                    null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                    new BigDecimal("100.00"), 0, new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("50.00"));

            for (SettlementCsvRow invalid : new SettlementCsvRow[]{
                    negativeUnitPrice, negativeTaxRate, negativeTotal, negativeCreditLimit, zeroQuantity}) {
                assertThatThrownBy(() -> monetaryValueRule.validate(invalid))
                        .isInstanceOf(BusinessRuleViolationException.class)
                        .extracting("errorCode").isEqualTo(MonetaryValueRule.ERROR_CODE);
            }
        }
    }

    @Nested
    @DisplayName("InvoiceDateRule Tests")
    class InvoiceDateRuleTests {

        @Test
        @DisplayName("Should pass when dueDate is equal to or after invoiceDate")
        void shouldPassWhenDueDateIsOnOrAfterInvoiceDate() {
            SettlementCsvRow sameDay = buildRow(
                    null, LocalDate.of(2026, 11, 15), LocalDate.of(2026, 11, 15),
                    new BigDecimal("100.00"), 1, new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("100.00"));

            assertThatNoException().isThrownBy(() -> invoiceDateRule.validate(validRow()));
            assertThatNoException().isThrownBy(() -> invoiceDateRule.validate(sameDay));
        }

        @Test
        @DisplayName("Should reject when dueDate is before invoiceDate with INVALID_INVOICE_DATE")
        void shouldRejectWhenDueDatePrecedesInvoiceDate() {
            SettlementCsvRow invertedDates = buildRow(
                    null, LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1),
                    new BigDecimal("100.00"), 1, new BigDecimal("100.00"), BigDecimal.ZERO, new BigDecimal("100.00"));

            assertThatThrownBy(() -> invoiceDateRule.validate(invertedDates))
                    .isInstanceOf(BusinessRuleViolationException.class)
                    .extracting("errorCode").isEqualTo(InvoiceDateRule.ERROR_CODE);
        }
    }

    @Nested
    @DisplayName("OverpaymentRule Tests")
    class OverpaymentRuleTests {

        @Test
        @DisplayName("Should pass when payment does not exceed totalAmount for new or existing invoice")
        void shouldPassWithinTotalAmount() {
            assertThatNoException().isThrownBy(() -> overpaymentRule.validate(validRow()));

            Invoice existingInvoice = Invoice.builder()
                    .invoiceNumber("INV-2026-001")
                    .totalAmount(new BigDecimal("1000.00"))
                    .paidAmount(new BigDecimal("600.00"))
                    .status(InvoiceStatus.PARTIALLY_PAID)
                    .build();

            assertThatNoException().isThrownBy(() -> overpaymentRule.validate(validRow(), existingInvoice));
        }

        @Test
        @DisplayName("Should reject single-row overpayment on new invoice with OVERPAYMENT_DETECTED")
        void shouldRejectSingleRowOverpayment() {
            SettlementCsvRow overpaidRow = buildRow(
                    null, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1),
                    new BigDecimal("1000.00"), 1, new BigDecimal("1000.00"), BigDecimal.ZERO, new BigDecimal("1000.01"));

            assertThatThrownBy(() -> overpaymentRule.validate(overpaidRow))
                    .isInstanceOf(BusinessRuleViolationException.class)
                    .extracting("errorCode").isEqualTo(OverpaymentRule.ERROR_CODE);
        }

        @Test
        @DisplayName("Should reject cumulative overpayment against existing invoice with OVERPAYMENT_DETECTED")
        void shouldRejectCumulativeOverpaymentOnExistingInvoice() {
            Invoice existingInvoice = Invoice.builder()
                    .invoiceNumber("INV-2026-001")
                    .totalAmount(new BigDecimal("1000.00"))
                    .paidAmount(new BigDecimal("750.00"))
                    .status(InvoiceStatus.PARTIALLY_PAID)
                    .build();

            assertThatThrownBy(() -> overpaymentRule.validate(validRow(), existingInvoice))
                    .isInstanceOf(BusinessRuleViolationException.class)
                    .extracting("errorCode").isEqualTo(OverpaymentRule.ERROR_CODE);
        }
    }

    @Test
    @DisplayName("Should register all three FinancialValidationRule components in Spring context")
    void shouldLoadAllRuleComponentsInSpringContext() {
        new ApplicationContextRunner()
                .withUserConfiguration(MonetaryValueRule.class, InvoiceDateRule.class, OverpaymentRule.class)
                .run(context -> {
                    var rules = context.getBeansOfType(FinancialValidationRule.class);
                    assertThat(rules).hasSize(3);
                    assertThat(rules.values())
                            .extracting(r -> r.getClass().getSimpleName())
                            .containsExactlyInAnyOrder("MonetaryValueRule", "InvoiceDateRule", "OverpaymentRule");
                });
    }
}
