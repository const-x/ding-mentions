package idv.const_x.dws.mentions.config;

import java.io.IOException;

public class RemoteConfigException extends IOException {
    private final String code;

    public RemoteConfigException(String code, String message) {
        super(message);
        this.code = code;
    }

    public RemoteConfigException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public boolean hasCode(String expected) {
        return expected != null && expected.equals(code);
    }
}
