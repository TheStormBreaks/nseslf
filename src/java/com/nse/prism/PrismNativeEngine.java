package com.nse.prism;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PrismNativeEngine {
    private static final Pattern KEY_VALUE_PATTERN = Pattern.compile("\"([^\"]+)\"\\s*:\\s*([-+]?\\d+(?:\\.\\d+)?)");
    private final Map<String, Integer> monthlyInstances = new LinkedHashMap<String, Integer>();

    public EvaluationResult evaluateScenario(int scenarioId) {
        return evaluateScenario(scenarioId, "");
    }

    public EvaluationResult evaluateScenario(int scenarioId, String marketPayload) {
        double nifty = 25000.0;
        double avgPrice = 1000.0;
        if (marketPayload != null && !marketPayload.isEmpty()) {
            nifty = extractDouble(marketPayload, "nifty", 25000.0);
            avgPrice = extractAveragePrice(marketPayload);
        }

        switch (scenarioId) {
            case 1:
                return evaluateRule(scenarioId, nifty, avgPrice, "Equity Derivatives", "Index Futures", "Member-ED-01", "Gross Notional", 3_500_000.0, 3_000_000.0, "V1", "INTRADAY", "V2", "MONTHLY", 0.12, 0.08, marketPayload);
            case 2:
                return evaluateRule(scenarioId, nifty, avgPrice, "Commodity Derivatives", "Commodity Futures", "Member-CD-04", "Margin Exposure", 2_200_000.0, 1_900_000.0, "V1", "MONTHLY", "V2", "MONTHLY", 0.10, 0.06, marketPayload);
            case 3:
                return evaluateRule(scenarioId, nifty, avgPrice, "Cash Equities", "Cash Delivery", "Client-CE-22", "Delivery Exposure", 1_650_000.0, 1_400_000.0, "V1", "INTRADAY", "V2", "INTRADAY", 0.08, 0.05, marketPayload);
            case 4:
                return evaluateRule(scenarioId, nifty, avgPrice, "Currency Derivatives", "FX Futures", "Client-CY-15", "Notional Exposure", 1_250_000.0, 1_050_000.0, "V1", "MONTHLY", "V2", "MONTHLY", 0.07, 0.04, marketPayload);
            default:
                return baseFallback(scenarioId);
        }
    }


    public List<EvaluationResult> evaluateAllScenarios(String marketPayload) {
        List<EvaluationResult> results = new ArrayList<EvaluationResult>();
        for (int i = 1; i <= 4; i++) {
            results.add(evaluateScenario(i, marketPayload));
        }
        return results;
    }

    private EvaluationResult evaluateRule(int scenarioId, double nifty, double avgPrice, String segment, String instrument, String member, String position, double baseMargin, double baseLimit, String v1Label, String v1Frequency, String v2Label, String v2Frequency, double v1ExposureFactor, double v2ExposureFactor, String marketPayload) {
        LocalDate today = LocalDate.now();
        boolean useV2 = !today.isBefore(LocalDate.of(2026, 1, 1));
        String version = useV2 ? v2Label : v1Label;
        String frequency = useV2 ? v2Frequency : v1Frequency;
        double exposureFactor = useV2 ? v2ExposureFactor : v1ExposureFactor;

        double marketFactor = (nifty - 25000.0) / 5000.0;
        double priceFactor = (avgPrice - 1000.0) / 1000.0;
        double baseExposure = computeBaseExposure(segment, scenarioId, nifty, avgPrice, marketFactor, priceFactor, exposureFactor);
        double currentExposure = round2(baseExposure);
        double limit = baseLimit + (useV2 ? 50000.0 : 0.0);
        double margin = baseMargin + (useV2 ? 25000.0 : 0.0);
        double breachAmount = Math.max(0.0, currentExposure - limit);
        String violationStatus = breachAmount > 0.0 ? "BREACH" : "WITHIN_LIMIT";
        String violationType = "NO_BREACH";
        double penaltyAmount = 0.0;
        String disablementStatus = "ALLOW";
        String actionRequired = "MONITOR";
        String meaningSummary = "Market movement stayed within the configured segment limit, so no penalty or disablement is applied.";
        int instanceCount = 1;
        if ("MONTHLY".equals(frequency)) {
            String monthlyKey = segment + "::" + today.getYear() + ":" + today.getMonthValue();
            instanceCount = monthlyInstances.containsKey(monthlyKey) ? monthlyInstances.get(monthlyKey) + 1 : 1;
            monthlyInstances.put(monthlyKey, instanceCount);
        }

        if (breachAmount > 0.0) {
            boolean waiverEligible = isWaiverEligible(segment, marketPayload, breachAmount);
            if (waiverEligible) {
                violationType = "VOLATILITY_EXCEPTION_WAIVER";
                penaltyAmount = 0.0;
                disablementStatus = "ALLOW";
                actionRequired = "MONITOR";
                meaningSummary = "Penalty waived because a sudden close-to-close Nifty move of at least 3% triggered the exception handler.";
            } else if ("Equity Derivatives".equals(segment)) {
                double shortfallRatio = breachAmount / Math.max(limit, 1.0);
                if (shortfallRatio >= 0.20) {
                    violationType = "POSITION_LIMIT_VIOLATION";
                    penaltyAmount = Math.max(5000.0, Math.min(100000.0, breachAmount * 0.01));
                    meaningSummary = "Applied the equity derivatives position-limit rule with a capped penalty based on the excess value.";
                } else if (shortfallRatio >= 0.10) {
                    violationType = "CLIENT_MARGIN_SHORT_REPORTING_BAND_B";
                    penaltyAmount = Math.max(1000.0, breachAmount * 0.01);
                    meaningSummary = "Applied the band-B margin short reporting rule for a shortfall above 10% of the applicable margin.";
                } else {
                    violationType = "SETTLEMENT_SHORTAGE";
                    penaltyAmount = Math.max(1000.0, breachAmount * 0.0007);
                    meaningSummary = "Applied the equity derivatives settlement-shortage rule at 0.07% per day of the shortage amount.";
                }
                penaltyAmount = applyDisablementSlab(penaltyAmount, instanceCount, 5000.0, 20000.0, 70000.0);
            } else if ("Commodity Derivatives".equals(segment)) {
                violationType = "OPEN_INTEREST_VIOLATION";
                penaltyAmount = Math.max(10000.0, breachAmount * 0.02);
                if (instanceCount > 3) {
                    penaltyAmount += 100000.0;
                }
                meaningSummary = "Applied the commodity derivatives open-interest violation rule with a penalty based on the value of the limit-exceeded position.";
            } else if ("Cash Equities".equals(segment)) {
                violationType = "FUNDS_SHORTAGE";
                penaltyAmount = Math.max(1000.0, breachAmount * 0.0007);
                if (instanceCount > 1) {
                    penaltyAmount += 5000.0 * Math.max(0, instanceCount - 1);
                }
                meaningSummary = "Applied the cash-equities funds-shortage rule at 0.07% per day of the shortage amount.";
            } else if ("Currency Derivatives".equals(segment)) {
                violationType = "INITIAL_MARGIN_VIOLATION";
                penaltyAmount = Math.max(5000.0, breachAmount * 0.0007);
                penaltyAmount = applyDisablementSlab(penaltyAmount, instanceCount, 5000.0, 20000.0, 70000.0);
                meaningSummary = "Applied the currency derivatives initial-margin violation rule using the prescribed 0.07% daily penalty on the shortfall.";
            } else {
                violationType = "MARGIN_SHORTFALL";
                penaltyAmount = Math.max(5000.0, breachAmount * 0.01);
                meaningSummary = "Applied the interest-rate derivatives margin shortfall rule with a capped percentage-based penalty.";
            }
            disablementStatus = penaltyAmount >= 50000.0 ? "DISABLE" : "ALLOW";
            actionRequired = penaltyAmount >= 50000.0 ? "SUSPEND_TRADING" : "ESCALATE_TO_RISK";
        }

        String calculationSummary = "marketFactor=(nifty-25000)/5000=" + formatNumber(marketFactor) + "; priceFactor=(avgPrice-1000)/1000=" + formatNumber(priceFactor) + "; baseExposure=" + formatNumber(baseExposure) + "; currentExposure=" + formatNumber(currentExposure) + "; limit=" + formatNumber(limit) + "; ruleApplied=" + violationType;
        return new EvaluationResult(segment, instrument, member, position, margin, limit, currentExposure, breachAmount, violationStatus, violationType, round2(penaltyAmount), disablementStatus, actionRequired, version, frequency, instanceCount, nifty, avgPrice, marketFactor, priceFactor, baseExposure, calculationSummary, meaningSummary);
    }

    private double computeBaseExposure(String segment, int scenarioId, double nifty, double avgPrice, double marketFactor, double priceFactor, double exposureFactor) {
        double baseExposure = 1000000.0 + (marketFactor * 200000.0) + (priceFactor * 150000.0);
        if ("Equity Derivatives".equals(segment)) {
            return round2(baseExposure * (0.95 + (scenarioId * 0.03)) + (nifty * 0.08));
        }
        if ("Commodity Derivatives".equals(segment)) {
            return round2(baseExposure * (0.90 + (scenarioId * 0.02)) + (avgPrice * 0.06));
        }
        if ("Cash Equities".equals(segment)) {
            return round2(baseExposure * (0.85 + (scenarioId * 0.02)) + (avgPrice * 0.04));
        }
        if ("Currency Derivatives".equals(segment)) {
            return round2(baseExposure * (0.88 + (scenarioId * 0.02)) + (nifty * exposureFactor));
        }
        return round2(baseExposure * (0.90 + (scenarioId * 0.025)) + (nifty * exposureFactor));
    }

    private double applyDisablementSlab(double penaltyAmount, int instanceCount, double tier2Amount, double tier6Amount, double tier11Amount) {
        if (instanceCount >= 11) {
            return round2(penaltyAmount + tier11Amount + 50000.0 * Math.max(0, instanceCount - 11));
        }
        if (instanceCount >= 6) {
            return round2(penaltyAmount + tier6Amount + 10000.0 * Math.max(0, instanceCount - 6));
        }
        if (instanceCount >= 2) {
            return round2(penaltyAmount + tier2Amount * Math.max(0, instanceCount - 1));
        }
        return round2(penaltyAmount);
    }

    private EvaluationResult baseFallback(int scenarioId) {
        return new EvaluationResult("Unknown", "N/A", "N/A", "N/A", 0.0, 0.0, 0.0, 0.0, "WITHIN_LIMIT", "NO_BREACH", 0.0, "ALLOW", "MONITOR", "V1", "INTRADAY", 1, 25000.0, 1000.0, 0.0, 0.0, 1000000.0, "No live market data", "Waiting for market input to compute risk.");
    }

    private String detectViolationType(double currentExposure, double limit) {
        if (currentExposure > limit * 1.20) {
            return "EXPOSURE_LIMIT_BREACH";
        }
        if (currentExposure > limit * 1.10) {
            return "MARGIN_UTILIZATION_BREACH";
        }
        return "EXPOSURE_LIMIT_BREACH";
    }

    private boolean isWaiverEligible(String segment, String marketPayload, double breachAmount) {
        if (!"Equity Derivatives".equals(segment) || breachAmount <= 0.0) {
            return false;
        }
        double niftyMovePercent = extractNiftyMovePercent(marketPayload);
        return Math.abs(niftyMovePercent) >= 3.0;
    }

    private double extractNiftyMovePercent(String payload) {
        if (payload == null || payload.isEmpty()) {
            return 0.0;
        }
        Matcher matcher = Pattern.compile("\"(niftyChangePercent|niftyMovePct|movePct)\"\\s*:\\s*([-+]?\\d+(?:\\.\\d+)?)").matcher(payload);
        if (matcher.find()) {
            return Double.parseDouble(matcher.group(2));
        }
        return 0.0;
    }

    private String formatNumber(double value) {
        return String.format("%.2f", value);
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private double extractDouble(String payload, String key, double fallback) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*([-+]?\\d+(?:\\.\\d+)?)").matcher(payload);
        if (matcher.find()) {
            return Double.parseDouble(matcher.group(1));
        }
        return fallback;
    }

    private double extractAveragePrice(String payload) {
        Map<String, Double> prices = new LinkedHashMap<String, Double>();
        Matcher matcher = KEY_VALUE_PATTERN.matcher(payload);
        while (matcher.find()) {
            String key = matcher.group(1);
            if ("nifty".equals(key) || "timestamp".equals(key) || "symbols".equals(key)) {
                continue;
            }
            prices.put(key, Double.parseDouble(matcher.group(2)));
        }
        if (prices.isEmpty()) {
            return 1000.0;
        }
        double sum = 0.0;
        for (Double value : prices.values()) {
            sum += value;
        }
        return sum / prices.size();
    }

    public static class EvaluationResult {
        private final String segment;
        private final String instrument;
        private final String member;
        private final String position;
        private final double margin;
        private final double limit;
        private final double currentExposure;
        private final double breachAmount;
        private final String violationStatus;
        private final String violationType;
        private final double penaltyAmount;
        private final String disablementStatus;
        private final String actionRequired;
        private final String ruleVersion;
        private final String frequency;
        private final int instanceCount;
        private final double niftyInput;
        private final double avgPriceInput;
        private final double marketFactor;
        private final double priceFactor;
        private final double baseExposure;
        private final String calculationSummary;
        private final String meaningSummary;

        public EvaluationResult(String segment, String instrument, String member, String position, double margin, double limit, double currentExposure, double breachAmount, String violationStatus, String violationType, double penaltyAmount, String disablementStatus, String actionRequired, String ruleVersion, String frequency, int instanceCount, double niftyInput, double avgPriceInput, double marketFactor, double priceFactor, double baseExposure, String calculationSummary, String meaningSummary) {
            this.segment = segment;
            this.instrument = instrument;
            this.member = member;
            this.position = position;
            this.margin = margin;
            this.limit = limit;
            this.currentExposure = currentExposure;
            this.breachAmount = breachAmount;
            this.violationStatus = violationStatus;
            this.violationType = violationType;
            this.penaltyAmount = penaltyAmount;
            this.disablementStatus = disablementStatus;
            this.actionRequired = actionRequired;
            this.ruleVersion = ruleVersion;
            this.frequency = frequency;
            this.instanceCount = instanceCount;
            this.niftyInput = niftyInput;
            this.avgPriceInput = avgPriceInput;
            this.marketFactor = marketFactor;
            this.priceFactor = priceFactor;
            this.baseExposure = baseExposure;
            this.calculationSummary = calculationSummary;
            this.meaningSummary = meaningSummary;
        }

        public String getSegment() { return segment; }
        public String getInstrument() { return instrument; }
        public String getMember() { return member; }
        public String getPosition() { return position; }
        public double getMargin() { return margin; }
        public double getLimit() { return limit; }
        public double getCurrentExposure() { return currentExposure; }
        public double getBreachAmount() { return breachAmount; }
        public String getViolationStatus() { return violationStatus; }
        public String getViolationType() { return violationType; }
        public double getPenaltyAmount() { return penaltyAmount; }
        public String getDisablementStatus() { return disablementStatus; }
        public String getActionRequired() { return actionRequired; }
        public String getRuleVersion() { return ruleVersion; }
        public String getFrequency() { return frequency; }
        public int getInstanceCount() { return instanceCount; }
        public double getNiftyInput() { return niftyInput; }
        public double getAvgPriceInput() { return avgPriceInput; }
        public double getMarketFactor() { return marketFactor; }
        public double getPriceFactor() { return priceFactor; }
        public double getBaseExposure() { return baseExposure; }
        public String getCalculationSummary() { return calculationSummary; }
        public String getMeaningSummary() { return meaningSummary; }

        public String toJson() {
            return "{\"segment\":\"" + escape(segment) + "\",\"instrument\":\"" + escape(instrument) + "\",\"member\":\"" + escape(member) + "\",\"position\":\"" + escape(position) + "\",\"margin\":" + margin + ",\"limit\":" + limit + ",\"currentExposure\":" + currentExposure + ",\"breachAmount\":" + breachAmount + ",\"violationStatus\":\"" + escape(violationStatus) + "\",\"violationType\":\"" + escape(violationType) + "\",\"penaltyAmount\":" + penaltyAmount + ",\"disablementStatus\":\"" + escape(disablementStatus) + "\",\"actionRequired\":\"" + escape(actionRequired) + "\",\"ruleVersion\":\"" + escape(ruleVersion) + "\",\"frequency\":\"" + escape(frequency) + "\",\"instanceCount\":" + instanceCount + ",\"niftyInput\":" + niftyInput + ",\"avgPriceInput\":" + avgPriceInput + ",\"marketFactor\":" + marketFactor + ",\"priceFactor\":" + priceFactor + ",\"baseExposure\":" + baseExposure + ",\"calculationSummary\":\"" + escape(calculationSummary) + "\",\"meaningSummary\":\"" + escape(meaningSummary) + "\"}";
        }

        private String escape(String value) {
            if (value == null) {
                return "";
            }
            return value.replace("\\", "\\\\").replace("\"", "\\\"");
        }
    }
}
