package kg.tulpar.geo.domain;

import kg.tulpar.common.domain.enums.TrafficSource;

public interface TrafficTilePort {

    record TilePayload(byte[] pngBytes, TrafficSource trafficSource) {
    }

    TilePayload fetchFlowTile(int z, int x, int y);
}
