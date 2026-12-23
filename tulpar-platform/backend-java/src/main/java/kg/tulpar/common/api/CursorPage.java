package kg.tulpar.common.api;

import java.util.List;
import java.util.function.Function;

public record CursorPage<T>(List<T> items, PageInfo pageInfo) {

    public static <T> CursorPage<T> of(
            List<T> fetchedPlusOne,
            int normalizedLimit,
            Function<T, CursorCodec.CursorToken> cursorExtractor
    ) {
        boolean hasNext = fetchedPlusOne.size() > normalizedLimit;
        List<T> items = hasNext ? fetchedPlusOne.subList(0, normalizedLimit) : fetchedPlusOne;
        String nextCursor = hasNext && !items.isEmpty()
                ? CursorCodec.encode(cursorExtractor.apply(items.getLast()))
                : null;
        return new CursorPage<>(List.copyOf(items), new PageInfo(nextCursor, hasNext, normalizedLimit));
    }
}
