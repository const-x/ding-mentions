package idv.const_x.dws.mentions.config;

import com.alibaba.fastjson.JSONObject;

import java.io.IOException;
import java.util.Collection;
import java.util.Map;

public interface IRemoteConfigClient {
    Map<String, Long> getVersions(Collection<String> configNames) throws IOException;

    RemoteConfigSnapshot get(String configName) throws IOException;

    RemoteConfigValue get(String configName, String key) throws IOException;

    RemoteConfigSnapshot save(String configName, JSONObject config) throws IOException;

    RemoteConfigSnapshot update(String configName, JSONObject delta) throws IOException;
}
