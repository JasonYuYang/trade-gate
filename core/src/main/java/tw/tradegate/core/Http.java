package tw.tradegate.core;

import java.io.IOException;

/** 只做 GET。連不上丟 IOException；有回應就回 Response，不管狀態碼。 */
public interface Http {
    Response get(String url) throws IOException;

    final class Response {
        public final int code;
        public final String body;

        public Response(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }
}
