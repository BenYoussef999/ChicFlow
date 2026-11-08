package com.chicflow.tunisia.utils;

/** The one formula for "percentage of the budget used" (used by Budget and Home). */
public final class BudgetMath {

    private BudgetMath() { }

    /**
     * 180 spent of a 300 budget -> 60. Returns 0 when there is no usable budget.
     *
     * Half percents round UP, exactly like the PHP server (58 of 400 = 14.5% -> 15%).
     * The calculation uses whole cents (integers) because with decimals Java would get
     * 14.499999999999998 and show 14%, while the server shows 15%.
     */
    public static int percent(double spent, double budget) {
        long budgetCents = Math.round(budget * 100.0);
        if (budgetCents <= 0) return 0;
        long spentCents = Math.round(spent * 100.0);
        return (int) ((spentCents * 200 + budgetCents) / (2 * budgetCents));
    }
}
