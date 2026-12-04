package vn.fpt.campusstay.service.setting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true)
class JdbcFeePolicy implements FeePolicy {

    private final JdbcClient jdbc;
    private final Parameters parameters;

    JdbcFeePolicy(JdbcClient jdbc, Parameters parameters) {
        this.jdbc = jdbc;
        this.parameters = parameters;
    }

    @Override
    public OptionalLong termPrice(long termId, long roomTypeId, long roomClassId) {
        // A Term's price table is a snapshot taken when it was published: a Room Type or Class made Inactive later
        // keeps its price for that Term (BE-3RD-03). Only defaults for new Terms skip inactive ones.
        Optional<Long> price = jdbc.sql("""
                SELECT p.price FROM cfg_term_price p
                WHERE p.term_id = :term AND p.room_type_id = :type AND p.room_class_id = :class
                """)
                .param("term", termId).param("type", roomTypeId).param("class", roomClassId)
                .query(Long.class).optional();
        return price.isPresent() ? OptionalLong.of(price.get()) : defaultTermPrice(roomTypeId, roomClassId);
    }

    @Override
    public boolean priced(long termId, long roomTypeId, long roomClassId) {
        return jdbc.sql("""
                SELECT NOT EXISTS (SELECT 1 FROM cfg_term_price WHERE term_id = :term)
                    OR EXISTS (SELECT 1 FROM cfg_term_price
                               WHERE term_id = :term AND room_type_id = :type AND room_class_id = :class)
                """).param("term", termId).param("type", roomTypeId).param("class", roomClassId)
                .query(Boolean.class).single();
    }

    @Override
    public OptionalLong defaultTermPrice(long roomTypeId, long roomClassId) {
        Optional<BigDecimal> raw = jdbc.sql("""
                SELECT t.base_price * (1 + c.surcharge_rate)
                FROM cfg_room_type t, cfg_room_class c
                WHERE t.id = :type AND c.id = :class AND t.status = 'ACTIVE' AND c.status = 'ACTIVE'
                """)
                .param("type", roomTypeId).param("class", roomClassId)
                .query(BigDecimal.class).optional();
        if (raw.isEmpty()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(roundUp(raw.get(), parameters.intValue("pricing.rounding_vnd")));
    }

    @Override
    public long price(long basePrice, BigDecimal surchargeRate) {
        return roundUp(BigDecimal.valueOf(basePrice).multiply(BigDecimal.ONE.add(surchargeRate)),
                parameters.intValue("pricing.rounding_vnd"));
    }

    @Override
    public BigDecimal depositRate(long termId) {
        BigDecimal percent = jdbc.sql("""
                SELECT COALESCE(t.deposit_percent, p.deposit_percent)
                FROM cfg_fee_policy p LEFT JOIN cfg_term t ON t.id = :term
                WHERE p.id = 1
                """)
                .param("term", termId).query(BigDecimal.class).single();
        return Decimals.plain(percent.movePointLeft(2));
    }

    @Override
    public BigDecimal depositRate() {
        BigDecimal percent = jdbc.sql("SELECT deposit_percent FROM cfg_fee_policy WHERE id = 1")
                .query(BigDecimal.class).single();
        return Decimals.plain(percent.movePointLeft(2));
    }

    @Override
    public long deposit(long termId, long termPrice) {
        return BigDecimal.valueOf(termPrice).multiply(depositRate(termId)).setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    @Override
    public long utilityDeposit(long termId) {
        return jdbc.sql("""
                SELECT COALESCE(t.utility_deposit, u.estimate_monthly * u.months_held)
                FROM cfg_utility_policy u LEFT JOIN cfg_term t ON t.id = :term
                WHERE u.id = 1
                """)
                .param("term", termId).query(Long.class).single();
    }

    @Override
    public long utilityDeposit() {
        return jdbc.sql("SELECT estimate_monthly * months_held FROM cfg_utility_policy WHERE id = 1")
                .query(Long.class).single();
    }

    @Override
    public Map<Long, RefundRule> refundRules() {
        Map<Long, RefundRule> result = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT id, trigger_code, description, refund_percent, approver_role FROM cfg_refund_rule
                ORDER BY sort_order, id
                """)
                .query((rs, i) -> new RefundRule(rs.getLong("id"), rs.getString("trigger_code"),
                        rs.getString("description"), Decimals.plain(rs.getBigDecimal("refund_percent")),
                        rs.getString("approver_role")))
                .list().forEach(r -> result.put(r.id(), r));
        return result;
    }

    @Override
    public java.util.List<RefundRule> customRules() {
        return jdbc.sql("""
                SELECT id, trigger_code, description, refund_percent, approver_role FROM cfg_refund_rule
                WHERE trigger_code = 'CUSTOM' AND active ORDER BY sort_order, id
                """)
                .query((rs, i) -> new RefundRule(rs.getLong("id"), rs.getString("trigger_code"),
                        rs.getString("description"), Decimals.plain(rs.getBigDecimal("refund_percent")),
                        rs.getString("approver_role")))
                .list();
    }

    @Override
    public Optional<RefundRule> refundRule(String triggerCode) {
        return jdbc.sql("""
                SELECT id, trigger_code, description, refund_percent, approver_role FROM cfg_refund_rule
                WHERE trigger_code = :code AND active ORDER BY sort_order, id LIMIT 1
                """)
                .param("code", triggerCode)
                .query((rs, i) -> new RefundRule(rs.getLong("id"), rs.getString("trigger_code"),
                        rs.getString("description"), Decimals.plain(rs.getBigDecimal("refund_percent")),
                        rs.getString("approver_role")))
                .optional();
    }

    @Override
    public int balanceDays() {
        return jdbc.sql("SELECT balance_days FROM cfg_fee_policy WHERE id = 1").query(Integer.class).single();
    }

    @Override
    public int lateMinHours() {
        return parameters.intValue("renewal.fee_min_hours");
    }

    /** {@code 10,350,001} with step 1,000 → {@code 10,351,000}. */
    static long roundUp(BigDecimal amount, int step) {
        BigDecimal s = BigDecimal.valueOf(Math.max(1, step));
        return amount.divide(s, 0, RoundingMode.CEILING).multiply(s).longValueExact();
    }
}
