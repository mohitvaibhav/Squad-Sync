package squadsync;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        DatabaseConnection database = new DatabaseConnection();
        if (args.length == 1 && args[0].equals("--check")) {
            try {
                System.out.println(SchemaInspector.inspect(database));
                TerminalApp.printTable(new SquadSyncService(database).dashboard(), System.out);
            } catch (Exception e) {
                System.err.println(Errors.message(e));
                System.exit(1);
            }
            return;
        }
        if (args.length != 0) {
            System.err.println("Usage: java -jar target/squadsync-jdbc.jar [--check]");
            System.exit(1);
        }
        new TerminalApp(new SquadSyncService(database), System.in, System.out).run();
    }
}
