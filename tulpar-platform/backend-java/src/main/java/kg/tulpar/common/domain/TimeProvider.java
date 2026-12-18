package kg.tulpar.common.domain;

import java.time.Clock;
import java.time.Instant;

public interface TimeProvider {
    Instant now();

    Clock clock();
}
