package tw.tradegate.core.practice;

/** 真實價格換成畫面價格。不公開：拿到比例就能反推真實價格，等於洩漏是哪個幣。 */
final class Scale {
    private final double base;

    Scale(double base) {
        this.base = base;
    }

    double of(double price) {
        // 先除再乘，第一根收盤才會剛好是 100
        return price / base * 100;
    }
}
