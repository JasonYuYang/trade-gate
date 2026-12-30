package tw.tradegate.core.watch;

import static org.junit.Assert.*;

import org.junit.Test;

import tw.tradegate.core.watch.CoinSearch.Hit;
import tw.tradegate.core.watch.CoinSearch.Status;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class CoinSearchTest {
    static final List<String> ALL = List.of("BTCUSDT", "ETHUSDT", "SOLVUSDT", "SOLUSDT", "BNSOLUSDT", "USDCUSDT",
            "TQQQBUSDT", "币安人生USDT", "1INCHUSDT", "LINKUSDT", "SUIUSDT");

    static List<String> find(String q) {
        List<String> out = new ArrayList<>();
        for (Hit h : CoinSearch.search(q, ALL, List.of("BTCUSDT"))) out.add(h.symbol);
        return out;
    }

    static Status status(String q) {
        return CoinSearch.search(q, ALL, List.of("BTCUSDT")).get(0).status;
    }

    @Test
    public void exactThenPrefixThenRest() {
        List<String> want = List.of("SOLUSDT", "SOLVUSDT", "BNSOLUSDT");
        for (String q : new String[]{"sol", " SOL ", "ｓｏｌ", "　Sol", "solusdt", "SOL/USDT", "sol-usdt"}) {
            assertEquals(q, want, find(q));
        }
    }

    @Test
    public void namesAndNonLatin() {
        assertEquals(List.of("BTCUSDT"), find("比特幣"));
        assertEquals(List.of("ETHUSDT"), find("ether"));
        assertEquals("SOLUSDT", find("Solana").get(0));
        assertEquals(List.of("币安人生USDT"), find("人生"));
        assertEquals(List.of("1INCHUSDT"), find("1i"));
    }

    @Test
    public void nothingToFind() {
        assertTrue(find("").isEmpty());
        assertTrue(find("   ").isEmpty());
        assertTrue(find(null).isEmpty());
        assertTrue(find("&symbol=BTC").isEmpty());
        assertTrue(find("沒這個幣").isEmpty());
    }

    @Test
    public void saysWhyItCannotBeAdded() {
        assertEquals(Status.STABLECOIN, status("usdc"));
        assertEquals(Status.STOCK, status("tqqq"));
        assertEquals(Status.IN_LIST, status("btc"));
        assertEquals(Status.AVAILABLE, status("link"));
    }

    @Test
    public void turkishPhoneStillFindsLink() {
        Locale old = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            assertEquals(List.of("LINKUSDT"), find("link"));
        } finally {
            Locale.setDefault(old);
        }
    }
}
