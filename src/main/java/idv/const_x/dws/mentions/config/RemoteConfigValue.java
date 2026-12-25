package idv.const_x.dws.mentions.config;

public final class RemoteConfigValue {
    private final boolean present;
    private final Object value;
    private final Long version;

    public RemoteConfigValue(boolean present, Object value, Long version) {
        this.present = present;
        this.value = value;
        this.version = version;
    }

    public boolean isPresent() {
        return present;
    }

    public Object getValue() {
        return value;
    }

    public Long getVersion() {
        return version;
    }
}
