package kg.tulpar;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@ActiveProfiles("test")
public abstract class AbstractPostgisIT {

    @ServiceConnection
    protected static final PostgreSQLContainer<?> POSTGIS = new PostgreSQLContainer<>(
            DockerImageName.parse("postgis/postgis:16-3.4-alpine").asCompatibleSubstituteFor("postgres")
    )
            .withDatabaseName("tulpardb")
            .withUsername("tulpar")
            .withPassword("tulpar_test_pw");

    static {
        POSTGIS.start();
    }
}
