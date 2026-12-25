package idv.const_x.dws.mentions.wechat;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.dws.mentions.config.IRemoteConfigClient;
import idv.const_x.dws.mentions.config.RemoteConfigException;
import idv.const_x.dws.mentions.config.RemoteConfigSnapshot;
import idv.const_x.dws.mentions.config.RemoteConfigValue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class WechatRemoteConfigClient implements IRemoteConfigClient {
    private static final String GET_VERSIONS_FUNCTION = "getJsonVersions";
    private static final String GET_FUNCTION = "getJsonData";
    private static final String SAVE_FUNCTION = "saveJsonData";
    private static final String UPDATE_FUNCTION = "updateJsonData";
    private static final int MAX_VERSION_NAMES = 100;

    private final WechatCloudFunctionClient cloudFunctionClient;

    public WechatRemoteConfigClient(WechatCloudFunctionClient cloudFunctionClient) {
        this.cloudFunctionClient = cloudFunctionClient;
    }

    @Override
    public Map<String, Long> getVersions(Collection<String> configNames) throws IOException {
        List<String> names = new ArrayList<String>(configNames);
        Map<String, Long> versions = new LinkedHashMap<String, Long>();
        for (int from = 0; from < names.size(); from += MAX_VERSION_NAMES) {
            int to = Math.min(names.size(), from + MAX_VERSION_NAMES);
            JSONArray batch = new JSONArray();
            batch.addAll(names.subList(from, to));
            JSONObject request = new JSONObject(true);
            request.put("names", batch);
            JSONObject response = checked(cloudFunctionClient.invoke(GET_VERSIONS_FUNCTION, request));
            JSONObject values = response.getJSONObject("versions");
            for (String name : names.subList(from, to)) {
                versions.put(name, values == null || values.get(name) == null ? null : values.getLong(name));
            }
        }
        return versions;
    }

    @Override
    public RemoteConfigSnapshot get(String configName) throws IOException {
        JSONObject response = checked(cloudFunctionClient.invoke(GET_FUNCTION, request(configName)));
        return snapshot(response, configName);
    }

    @Override
    public RemoteConfigValue get(String configName, String key) throws IOException {
        JSONObject request = request(configName);
        request.put("key", key);
        JSONObject response = checked(cloudFunctionClient.invoke(GET_FUNCTION, request));
        return new RemoteConfigValue(response.getBooleanValue("has"), response.get("value"), response.getLong("version"));
    }

    @Override
    public RemoteConfigSnapshot save(String configName, JSONObject config) throws IOException {
        return write(SAVE_FUNCTION, configName, config);
    }

    @Override
    public RemoteConfigSnapshot update(String configName, JSONObject delta) throws IOException {
        return write(UPDATE_FUNCTION, configName, delta);
    }

    private RemoteConfigSnapshot write(String functionName, String configName, JSONObject value) throws IOException {
        JSONObject request = request(configName);
        request.put("data", value == null ? new JSONObject(true) : value);
        return snapshot(checked(cloudFunctionClient.invoke(functionName, request)), configName);
    }

    private static RemoteConfigSnapshot snapshot(JSONObject response, String fallbackName) {
        String name = response.getString("name");
        JSONObject data = response.getJSONObject("data");
        return new RemoteConfigSnapshot(name == null ? fallbackName : name, response.getLong("version"),
                data == null ? new JSONObject(true) : data);
    }

    private static JSONObject checked(JSONObject response) throws RemoteConfigException {
        if (response != null && response.getBooleanValue("success")) return response;
        String code = response == null ? null : response.getString("code");
        String error = response == null ? "微信云函数未返回数据" : response.getString("error");
        throw new RemoteConfigException(code, error == null ? "远程配置操作失败" : error);
    }

    private static JSONObject request(String configName) {
        JSONObject request = new JSONObject(true);
        request.put("name", configName);
        return request;
    }
}
