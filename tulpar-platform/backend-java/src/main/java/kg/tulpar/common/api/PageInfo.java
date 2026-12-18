package kg.tulpar.common.api;

public record PageInfo(String nextCursor, boolean hasNext, int limit) {
}
