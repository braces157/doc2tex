package dev.doc2tex.team;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import dev.doc2tex.team.OrbitFinanceController.Cost;

record OrbitFinanceReport(List<Cost> costs, String allocated, String spent, String monthly,
                          Map<String, Totals> categories, Map<UUID, Balance> balances) {
    record Totals(String allocated, String spent, String monthly) {}
    record Balance(String paid, String share, String net) {}

    static OrbitFinanceReport of(List<Cost> costs) {
        var categories = new TreeMap<String, Totals>(String.CASE_INSENSITIVE_ORDER);
        var balances = new LinkedHashMap<UUID, Balance>();
        BigDecimal allocated = BigDecimal.ZERO, spent = BigDecimal.ZERO, monthly = BigDecimal.ZERO;
        for (Cost cost : costs) {
            BigDecimal amount = new BigDecimal(cost.amount());
            Totals previous = categories.getOrDefault(cost.category(), new Totals("0.00", "0.00", "0.00"));
            String plan = previous.allocated(), actual = previous.spent(), recurring = previous.monthly();
            switch (cost.kind()) {
                case ALLOCATION -> {
                    allocated = allocated.add(amount);
                    plan = money(new BigDecimal(plan).add(amount));
                }
                case EXPENSE -> {
                    spent = spent.add(amount);
                    actual = money(new BigDecimal(actual).add(amount));
                    if (!cost.splitBetween().isEmpty()) split(cost, amount, balances);
                }
                case SUBSCRIPTION -> {
                    monthly = monthly.add(amount);
                    recurring = money(new BigDecimal(recurring).add(amount));
                }
            }
            categories.put(cost.category(), new Totals(plan, actual, recurring));
        }
        return new OrbitFinanceReport(costs, money(allocated), money(spent), money(monthly), categories, balances);
    }

    private static void split(Cost cost, BigDecimal amount, Map<UUID, Balance> balances) {
        add(balances, cost.paidBy(), amount, BigDecimal.ZERO);
        long cents = amount.movePointRight(2).longValueExact();
        int count = cost.splitBetween().size();
        for (int i = 0; i < count; i++) {
            long share = cents / count + (i < cents % count ? 1 : 0);
            add(balances, cost.splitBetween().get(i), BigDecimal.ZERO, BigDecimal.valueOf(share, 2));
        }
    }

    private static void add(Map<UUID, Balance> balances, UUID id, BigDecimal paid, BigDecimal share) {
        Balance previous = balances.get(id);
        if (previous != null) {
            paid = paid.add(new BigDecimal(previous.paid()));
            share = share.add(new BigDecimal(previous.share()));
        }
        balances.put(id, new Balance(money(paid), money(share), money(paid.subtract(share))));
    }

    private static String money(BigDecimal amount) {
        return amount.setScale(2).toPlainString();
    }
}
