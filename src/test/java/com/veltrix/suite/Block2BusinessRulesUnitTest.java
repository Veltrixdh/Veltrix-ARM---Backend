package com.veltrix.suite;

import com.veltrix.suite.dto.DashboardAndReportDtos.ScenarioResponse;
import com.veltrix.suite.dto.FinanceDtos.BudgetVarianceResponse;
import com.veltrix.suite.model.Budget;
import com.veltrix.suite.model.FinanceRecord;
import com.veltrix.suite.model.Opportunity;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.service.CrmService;
import com.veltrix.suite.service.CsvSanitizer;
import com.veltrix.suite.service.DashboardService;
import com.veltrix.suite.service.FinanceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Fast JUnit 5 + Mockito unit tests following Arrange-Act-Assert (spring-boot-backend skill).
 */
@ExtendWith(MockitoExtension.class)
class Block2BusinessRulesUnitTest {

    @Test
    void shouldCalculateScenarioExactSpecExample_CMD03_CA03() {
        // Arrange: 120 opportunities at 10%, 2.5M ticket, 8.5M costs -> 12 closures, 30M revenue, 21.5M result
        int opportunities = 120;
        BigDecimal rate = new BigDecimal("10");
        BigDecimal ticket = new BigDecimal("2500000");
        BigDecimal costs = new BigDecimal("8500000");

        // Act
        ScenarioResponse res = DashboardService.calculateScenario(opportunities, rate, ticket, costs, BigDecimal.ZERO);

        // Assert
        assertThat(res.simulated()).isTrue();
        assertThat(res.projectedClosures()).isEqualTo(12L);
        assertThat(res.projectedRevenue()).isEqualByComparingTo("30000000.00");
        assertThat(res.projectedResult()).isEqualByComparingTo("21500000.00");
    }

    @Test
    void shouldRejectScenarioRateOutsideZeroToHundred_CMD03_CA03() {
        assertThatThrownBy(() -> DashboardService.calculateScenario(
                100, new BigDecimal("120"), new BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("0 y 100");
    }

    @Test
    void shouldCalculateWeightedPipelineOnlyForOpenOpportunities_CRM04_CA02() {
        // Arrange
        Opportunity open1 = new Opportunity("o1", "org", "A", "C1", new BigDecimal("10000000"), "proposal", 50, LocalDate.now());
        Opportunity open2 = new Opportunity("o2", "org", "B", "C2", new BigDecimal("20000000"), "negotiation", 80, LocalDate.now());
        Opportunity won = new Opportunity("o3", "org", "C", "C3", new BigDecimal("50000000"), "won", 100, LocalDate.now());
        Opportunity lost = new Opportunity("o4", "org", "D", "C4", new BigDecimal("30000000"), "lost", 0, LocalDate.now());

        // Act
        BigDecimal weighted = CrmService.calculateWeightedPipeline(List.of(open1, open2, won, lost));

        // Assert: 5M + 16M = 21M (won & lost excluded)
        assertThat(weighted).isEqualByComparingTo("21000000.00");
    }

    @Test
    void shouldHandleZeroBudgetWithoutDivideByZero_FIN04_CA02() {
        // Arrange
        Budget zeroBudget = new Budget("b1", "org", "Marketing", "2026-12", BigDecimal.ZERO, "admin@test.com");
        FinanceRecord exp = new FinanceRecord("f1", "org", "Ads", new BigDecimal("500000"), "expenses", "confirmed", "confirmed", "Meta", "Marketing", LocalDate.of(2026, 12, 1));

        // Act
        BudgetVarianceResponse variance = FinanceService.calculateSingleBudgetVariance(zeroBudget, List.of(exp));

        // Assert
        assertThat(variance.variancePercent()).isNull();
        assertThat(variance.variancePercentLabel()).isEqualTo("No aplicable");
        assertThat(variance.confirmedSpent()).isEqualByComparingTo("500000.00");
    }

    @Test
    void shouldEscapeCsvFormulaInjectionPayloads_REP02_CA01() {
        // Arrange & Act & Assert
        assertThat(CsvSanitizer.cell("=SUM(A1:A2)")).isEqualTo("'=SUM(A1:A2)");
        assertThat(CsvSanitizer.cell("+cmd|' /C calc'!A0")).isEqualTo("'+cmd|' /C calc'!A0");
        assertThat(CsvSanitizer.cell("-1+1")).isEqualTo("'-1+1");
        assertThat(CsvSanitizer.cell("@HYPERLINK(\"http://evil\")")).isEqualTo("\"'@HYPERLINK(\"\"http://evil\"\")\"");
        assertThat(CsvSanitizer.cell("Normal Text")).isEqualTo("Normal Text");
    }
}
