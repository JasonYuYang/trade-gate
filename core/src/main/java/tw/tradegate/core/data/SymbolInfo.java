package tw.tradegate.core.data;

import tw.tradegate.rules.CoinRules;
import tw.tradegate.rules.Filters;

import java.util.Set;

/** exchangeInfo 裡一個交易對的資料。 */
public final class SymbolInfo {
    public static final String TRADING = "TRADING";

    public final String symbol, base, quote;
    /** 幣安的狀態原文：TRADING、BREAK、HALT…。沒有開放現貨交易時是 NO_SPOT。 */
    public final String status;
    /** 下單限制有缺漏時是 null；其他欄位照樣能用。 */
    public final Filters filters;
    /** 有要求權限時才有內容。 */
    public final Set<String> permissions;

    SymbolInfo(String symbol, String base, String quote, String status, Filters filters, Set<String> permissions) {
        this.symbol = symbol;
        this.base = base;
        this.quote = quote;
        this.status = status;
        this.filters = filters;
        this.permissions = permissions;
    }

    public boolean trading() {
        return TRADING.equals(status);
    }

    public boolean leveraged() {
        return permissions.contains("LEVERAGED");
    }

    public boolean stock() {
        return permissions.contains(CoinRules.STOCK_PERMISSION);
    }
}
