package kg.tulpar.geo.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.geo.domain.TrafficTilePort;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class TrafficTileService {

    private static final int MAX_ZOOM = 22;

    private final TrafficTilePort trafficTilePort;

    public TrafficTileService(TrafficTilePort trafficTilePort) {
        this.trafficTilePort = trafficTilePort;
    }

    public TrafficTilePort.TilePayload getFlowTile(int z, int x, int y) {
        if (z < 0 || z > MAX_ZOOM) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Tile zoom must be between 0 and " + MAX_ZOOM + ".",
                    List.of(new FieldValidationError("z", "OUT_OF_RANGE", "Zoom out of range"))
            );
        }
        long maxCoord = 1L << z;
        if (x < 0 || y < 0 || x >= maxCoord || y >= maxCoord) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Tile coordinates out of range for zoom level " + z + ".",
                    List.of(new FieldValidationError("xy", "OUT_OF_RANGE", "Invalid tile x/y"))
            );
        }
        return trafficTilePort.fetchFlowTile(z, x, y);
    }
}
