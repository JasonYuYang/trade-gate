package tw.tradegate.core.practice;

import org.json.JSONException;
import org.json.JSONObject;

import tw.tradegate.core.Kv;

/**
 * 答題統計：符合規則幾題，訊號題和非訊號題分開算。
 * 只算有沒有照規則，不算賺賠；練習的樣本不能拿來說策略有沒有用。
 */
public final class Score {
    static final String KEY = "practice.score";

    private final Kv kv;
    private int signalMatched, signalMissed, otherMatched, otherMissed;
    private boolean unreadable;

    public Score(Kv kv) {
        this.kv = kv;
        String text = kv.get(KEY);
        if (text == null) return;
        try {
            JSONObject o = new JSONObject(text);
            int a = count(o, "signalMatched"), b = count(o, "signalMissed");
            int c = count(o, "otherMatched"), d = count(o, "otherMissed");
            signalMatched = a;
            signalMissed = b;
            otherMatched = c;
            otherMissed = d;
        } catch (JSONException e) {
            unreadable = true;
        }
    }

    private static int count(JSONObject o, String key) throws JSONException {
        int n = o.getInt(key);
        if (n < 0) throw new JSONException(key);
        return n;
    }

    /** 存的紀錄讀不出來，所以從 0 開始；畫面要說明，不能默默歸零。 */
    public boolean unreadable() {
        return unreadable;
    }

    public int signalMatched() {
        return signalMatched;
    }

    public int signalMissed() {
        return signalMissed;
    }

    public int otherMatched() {
        return otherMatched;
    }

    public int otherMissed() {
        return otherMissed;
    }

    /** 每題作答後呼叫一次，立刻存起來；存不進去就丟例外，數字也不變。 */
    public void add(Verdict v) {
        boolean s = v.signalQuestion, m = v.matched;
        store(signalMatched + (s && m ? 1 : 0), signalMissed + (s && !m ? 1 : 0),
                otherMatched + (!s && m ? 1 : 0), otherMissed + (!s && !m ? 1 : 0));
    }

    public void reset() {
        store(0, 0, 0, 0);
    }

    private void store(int a, int b, int c, int d) {
        try {
            kv.put(KEY, new JSONObject().put("signalMatched", a).put("signalMissed", b)
                    .put("otherMatched", c).put("otherMissed", d).toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        signalMatched = a;
        signalMissed = b;
        otherMatched = c;
        otherMissed = d;
        unreadable = false;
    }
}
