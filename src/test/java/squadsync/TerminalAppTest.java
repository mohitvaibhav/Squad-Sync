package squadsync;

import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class TerminalAppTest {
    private String run(String commands) {
        var output = new ByteArrayOutputStream();
        var service = new SquadSyncService(new DatabaseConnection(Path.of("missing-test-config")));
        new TerminalApp(service, new ByteArrayInputStream(commands.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(output)).run();
        return output.toString(StandardCharsets.UTF_8);
    }

    @Test void invalidInputAndMissingUserDoNotStopTheMenu() {
        String result = run("abc\n99\n5\n9\n3\n0\n0\n");
        assertTrue(result.contains("Enter a whole number."));
        assertTrue(result.contains("Choose a number from the menu."));
        assertTrue(result.contains("Select a user from the main menu first."));
        assertTrue(result.contains("9. User roles & access"));
        assertTrue(result.contains("Goodbye."));
    }

    @Test void endOfInputInSubmenuExitsCleanly() {
        assertTrue(run("4\n").contains("Input closed. Goodbye."));
    }

    @Test void databaseFailureReturnsToMenu() {
        String result = run("2\n0\n");
        assertTrue(result.contains("Error:"));
        assertTrue(result.contains("Goodbye."));
    }

    @Test void resultDisplayKeepsNullsAndFullMessages() {
        var output = new ByteArrayOutputStream();
        TerminalApp.printTable(new DataTable(List.of("ID", "Message", "Reviewed"),
                List.of(Arrays.asList(1, "A long message\nwith another line", null))), new PrintStream(output));
        String result = output.toString(StandardCharsets.UTF_8);
        assertTrue(result.contains("Message: A long message\nwith another line"));
        assertTrue(result.contains("Reviewed: -"));
    }
}
