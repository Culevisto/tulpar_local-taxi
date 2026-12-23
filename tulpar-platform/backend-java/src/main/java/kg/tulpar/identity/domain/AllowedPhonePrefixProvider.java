package kg.tulpar.identity.domain;

import java.util.Set;

public interface AllowedPhonePrefixProvider {
    Set<String> allowedPrefixes();
}
