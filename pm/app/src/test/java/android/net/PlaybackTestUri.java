package android.net;

import android.os.Parcel;
import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Local JVM fixture: Android's mockable SDK does not supply a concrete Uri. */
public final class PlaybackTestUri extends Uri {
    private final URI value;
    public PlaybackTestUri(String raw) { value = URI.create(raw); }
    @Override public Builder buildUpon() { throw new UnsupportedOperationException(); }
    @Override public String getAuthority() { return value.getAuthority(); }
    @Override public String getEncodedAuthority() { return value.getRawAuthority(); }
    @Override public String getEncodedFragment() { return value.getRawFragment(); }
    @Override public String getEncodedPath() { return value.getRawPath(); }
    @Override public String getEncodedQuery() { return value.getRawQuery(); }
    @Override public String getEncodedSchemeSpecificPart() { return value.getRawSchemeSpecificPart(); }
    @Override public String getEncodedUserInfo() { return value.getRawUserInfo(); }
    @Override public String getFragment() { return value.getFragment(); }
    @Override public String getHost() { return value.getHost(); }
    @Override public String getLastPathSegment() {
        List<String> parts = getPathSegments();
        return parts.isEmpty() ? null : parts.get(parts.size() - 1);
    }
    @Override public String getPath() { return value.getPath(); }
    @Override public List<String> getPathSegments() {
        String path = value.getPath();
        return path == null || path.isEmpty() ? Collections.emptyList() : Arrays.asList(path.replaceFirst("^/", "").split("/"));
    }
    @Override public int getPort() { return value.getPort(); }
    @Override public String getQuery() { return value.getQuery(); }
    @Override public String getScheme() { return value.getScheme(); }
    @Override public String getSchemeSpecificPart() { return value.getSchemeSpecificPart(); }
    @Override public String getUserInfo() { return value.getUserInfo(); }
    @Override public boolean isHierarchical() { return !value.isOpaque(); }
    @Override public boolean isRelative() { return !value.isAbsolute(); }
    @Override public String toString() { return value.toString(); }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel dest, int flags) { throw new UnsupportedOperationException(); }
}
