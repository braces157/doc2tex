package dev.doc2tex;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@EnableConfigurationProperties({AppProperties.class, AiLayoutSettings.class, HostingProperties.class})
public class Doc2TexApplication {
    @Bean
    HikariDataSource inboxDataSource(AppProperties properties, HostingProperties hosting) {
        var pool = new HikariDataSource();
        if (hosting.inboxEnabled()) {
            Path root = Path.of(properties.dataDir()).toAbsolutePath().normalize();
            JobStore.checkUnlinked(root.resolve("inbox.mv.db"));
            if (root.toString().contains(";")) throw new IllegalArgumentException("Unsupported data directory name.");
            pool.setJdbcUrl("jdbc:h2:file:" + root.resolve("inbox")
                    + ";DB_CLOSE_ON_EXIT=FALSE;TRACE_LEVEL_FILE=0;WRITE_DELAY=0");
            pool.setMaximumPoolSize(4);
            pool.setMinimumIdle(0);
        }
        return pool;
    }

    public static void main(String[] args) throws java.io.IOException {
        PackagedRuntime.acquire();
        SpringApplication.run(Doc2TexApplication.class, args);
    }
}
