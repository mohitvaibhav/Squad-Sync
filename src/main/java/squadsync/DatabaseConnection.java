package squadsync;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/** Opens a fresh connection per background task; credentials are never bundled. */
public final class DatabaseConnection {
    private final Path configuration;

    public DatabaseConnection() {
        this(Path.of(System.getProperty("squadsync.config", "database.properties")));
    }

    public DatabaseConnection(Path configuration) { this.configuration = configuration; }

    public Connection open() throws SQLException {
        Properties file = new Properties();
        try (Reader reader = Files.newBufferedReader(configuration, StandardCharsets.UTF_8)) {
            file.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            throw new SQLException("Cannot read database.properties. Copy the example to the project root and configure it.", "CFG01");
        }
        String url = file.getProperty("db.url", "").trim();
        String username = file.getProperty("db.username", "").trim();
        if (!url.startsWith("jdbc:mysql://") || username.isBlank()
                || username.equals("YOUR_MYSQL_USERNAME") || !file.containsKey("db.password")) {
            throw new SQLException("Set db.url, db.username and db.password in database.properties.", "CFG01");
        }
        Properties connection = new Properties();
        connection.setProperty("user", username);
        connection.setProperty("password", file.getProperty("db.password"));
        connection.setProperty("connectTimeout", "5000");
        connection.setProperty("socketTimeout", "15000");
        // Local TCP connection; default Connector/J TLS negotiation remains enabled.
        connection.setProperty("allowMultiQueries", "false");
        return DriverManager.getConnection(url, connection);
    }
}
