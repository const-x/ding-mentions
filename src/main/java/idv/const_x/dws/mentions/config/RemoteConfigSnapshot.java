package idv.const_x.dws.mentions.config;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

public final class RemoteConfigSnapshot {
    private final String name;
    private final Long version;
    private final JSONObject data;

    public RemoteConfigSnapshot(String name, Long version, JSONObject data) {
        this.name = name;
        this.version = version;
        this.data = copy(data);
    }

    public String getName() {
        return name;
    }

    public Long getVersion() {
        return version;
    }

    public JSONObject getData() {
        return copy(data);
    }

    private static JSONObject copy(JSONObject value) {
        return value == null ? new JSONObject(true) : JSON.parseObject(value.toJSONString());
    }
}
