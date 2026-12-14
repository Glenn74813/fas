package ph.gov.pcso.fas.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Generates the data dictionary, the ERDs and the migration history (MP 23-10, 23-12, 23-14) from the database the
 * migrations build, with each table's and column's description taken from the comments in the migration scripts.
 * The documents in {@code docs/technical} must be current: when the schema changes this test fails until they are
 * regenerated with {@code ./mvnw verify -Dit.test=SchemaDocsIT -Dfas.docs.write=true}.
 */
@Tag("MP-23-12")
class SchemaDocsIT extends SqlServerIntegrationTest {

    static final Path DOCS = Path.of("..", "docs", "technical");
    static final Path MIGRATIONS = Path.of("src", "main", "resources", "db", "migration");
    static final Path SOURCES = Path.of("src", "main", "java");

    /** Schema → the module that owns it (each module's tables are its own; others read them only through APIs or published views). */
    static final Map<String, String> MODULES = new LinkedHashMap<>();

    static {
        String[][] m = {{"org", "Organization"}, {"iam", "Identity and access"}, {"cfg", "System configuration"}, {"wf", "Workflow"},
            {"aud", "Audit"}, {"ntf", "Notifications"}, {"doc", "Documents"}, {"imp", "Imports"}, {"intg", "Integration"},
            {"ops", "Operations"}, {"acct", "Accounting"}, {"rpt", "Financial reporting"}, {"bud", "Budget"}, {"sup", "Suppliers"},
            {"cash", "Cash management"}, {"chk", "Check management"}, {"brec", "Bank reconciliation"}, {"ap", "Accounts payable"},
            {"ar", "Accounts receivable"}, {"rev", "Revenue allocation"}, {"procurement", "Procurement"}, {"inv", "Inventory"},
            {"fa", "Fixed assets and property"}, {"bill", "Billing and e-invoicing"}, {"coa", "COA audit findings"}, {"ai", "AI assistant"}};
        for (var e : m) {
            MODULES.put(e[0], e[1]);
        }
    }

    record Column(String name, String type, boolean nullable, boolean identity, String defaultValue) {}

    record ForeignKey(String name, List<String> columns, String target, List<String> targetColumns) {}

    static final class Table {
        final String schema;
        final String name;
        final boolean view;
        final List<Column> columns = new ArrayList<>();
        final List<String> primaryKey = new ArrayList<>();
        final List<ForeignKey> foreignKeys = new ArrayList<>();
        final List<String> uniques = new ArrayList<>();
        final Map<String, String> checks = new TreeMap<>();
        final List<String> indexes = new ArrayList<>();

        Table(String schema, String name, boolean view) {
            this.schema = schema;
            this.name = name;
            this.view = view;
        }

        String qualified() {
            return schema + "." + name;
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void theGeneratedDocumentsAreCurrent() throws IOException {
        var tables = catalog();
        var notes = new Notes(MIGRATIONS);
        notes.entities(SOURCES);
        var extra = new java.util.Properties();
        try (var in = SchemaDocsIT.class.getResourceAsStream("/schema-notes.properties")) {
            extra.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        }
        // schema.table describes a table, schema.table.column a column (Increment 150)
        extra.forEach((k, v) -> (((String) k).chars().filter(ch -> ch == '.').count() == 2 ? notes.columns : notes.tables)
                .putIfAbsent((String) k, (String) v));
        assertThat(tables.keySet()).as("every table is described (migration comment, entity Javadoc or schema-notes.properties)")
                .allMatch(notes.tables::containsKey);
        assertThat(tables.keySet().stream().map(k -> k.substring(0, k.indexOf('.'))).distinct())
                .as("every schema belongs to a module").allMatch(MODULES::containsKey);

        var files = new TreeMap<String, String>();
        files.put("README.md", index(tables));
        for (var schema : MODULES.keySet()) {
            var own = tables.values().stream().filter(t -> t.schema.equals(schema)).toList();
            if (own.isEmpty()) {
                continue;
            }
            files.put("data-dictionary/" + schema + ".md", dictionary(schema, own, notes));
            files.put("erd/" + schema + ".md", erd(schema, own, tables));
        }
        files.put("migrations.md", migrations(notes));
        files.putAll(catalogues());

        var write = Boolean.getBoolean("fas.docs.write") || !Files.exists(DOCS.resolve("README.md"));
        for (var f : files.entrySet()) {
            var path = DOCS.resolve(f.getKey());
            if (write) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, f.getValue(), StandardCharsets.UTF_8);
            }
            assertThat(Files.exists(path) ? Files.readString(path, StandardCharsets.UTF_8) : "")
                    .as("docs/technical/" + f.getKey() + " is out of date: rerun with -Dfas.docs.write=true").isEqualTo(f.getValue());
        }
    }

    // ---------------------------------------------------------------- catalog

    private Map<String, Table> catalog() {
        var tables = new TreeMap<String, Table>();
        jdbc.query("""
                SELECT s.name, o.name, o.type FROM sys.objects o JOIN sys.schemas s ON s.schema_id = o.schema_id
                WHERE o.type IN ('U', 'V') AND o.is_ms_shipped = 0 AND s.name <> 'dbo'""", rs -> {
            var t = new Table(rs.getString(1), rs.getString(2), rs.getString(3).trim().equals("V"));
            tables.put(t.qualified(), t);
        });
        jdbc.query("""
                SELECT s.name, o.name, c.name, ty.name, c.max_length, c.precision, c.scale, c.is_nullable, c.is_identity,
                       dc.definition
                FROM sys.columns c JOIN sys.objects o ON o.object_id = c.object_id JOIN sys.schemas s ON s.schema_id = o.schema_id
                JOIN sys.types ty ON ty.user_type_id = c.user_type_id
                LEFT JOIN sys.default_constraints dc ON dc.object_id = c.default_object_id
                WHERE o.type IN ('U', 'V') AND o.is_ms_shipped = 0 AND s.name <> 'dbo'
                ORDER BY s.name, o.name, c.column_id""", rs -> {
            var t = tables.get(rs.getString(1) + "." + rs.getString(2));
            t.columns.add(new Column(rs.getString(3), type(rs.getString(4), rs.getInt(5), rs.getInt(6), rs.getInt(7)),
                    rs.getBoolean(8), rs.getBoolean(9), rs.getString(10)));
        });
        jdbc.query("""
                SELECT s.name, o.name, i.name, i.is_primary_key, i.is_unique_constraint, i.is_unique, i.has_filter, c.name, ic.is_included_column
                FROM sys.indexes i JOIN sys.objects o ON o.object_id = i.object_id JOIN sys.schemas s ON s.schema_id = o.schema_id
                JOIN sys.index_columns ic ON ic.object_id = i.object_id AND ic.index_id = i.index_id
                JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id
                WHERE o.type = 'U' AND o.is_ms_shipped = 0 AND s.name <> 'dbo' AND i.name IS NOT NULL
                ORDER BY s.name, o.name, i.name, ic.is_included_column, ic.key_ordinal, ic.index_column_id""", rs -> {
            var t = tables.get(rs.getString(1) + "." + rs.getString(2));
            if (rs.getBoolean(4)) {
                t.primaryKey.add(rs.getString(8));
                return;
            }
            var label = rs.getString(3);
            var kind = rs.getBoolean(5) ? "unique" : rs.getBoolean(6) ? "unique index" : "index";
            var key = (kind.equals("index") ? "" : kind + ": ") + label;
            var list = kind.equals("unique") ? t.uniques : t.indexes;
            var prefix = key + " (";
            var at = -1;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).startsWith(prefix)) {
                    at = i;
                }
            }
            var col = rs.getBoolean(9) ? "+" + rs.getString(8) : rs.getString(8);
            if (at < 0) {
                list.add(prefix + col + ")" + (rs.getBoolean(7) ? " filtered" : ""));
            } else {
                var old = list.get(at);
                var close = old.lastIndexOf(')');
                list.set(at, old.substring(0, close) + ", " + col + old.substring(close));
            }
        });
        var fks = new LinkedHashMap<String, ForeignKey>();
        var owners = new HashMap<String, Table>();
        jdbc.query("""
                SELECT s.name, o.name, fk.name, pc.name, rs.name, ro.name, rc.name
                FROM sys.foreign_keys fk JOIN sys.objects o ON o.object_id = fk.parent_object_id JOIN sys.schemas s ON s.schema_id = o.schema_id
                JOIN sys.objects ro ON ro.object_id = fk.referenced_object_id JOIN sys.schemas rs ON rs.schema_id = ro.schema_id
                JOIN sys.foreign_key_columns fc ON fc.constraint_object_id = fk.object_id
                JOIN sys.columns pc ON pc.object_id = fc.parent_object_id AND pc.column_id = fc.parent_column_id
                JOIN sys.columns rc ON rc.object_id = fc.referenced_object_id AND rc.column_id = fc.referenced_column_id
                WHERE s.name <> 'dbo' ORDER BY s.name, o.name, fk.name, fc.constraint_column_id""", rs -> {
            var key = rs.getString(1) + "." + rs.getString(2) + "." + rs.getString(3);
            var fkName = rs.getString(3);
            var target = rs.getString(5) + "." + rs.getString(6);
            var fk = fks.computeIfAbsent(key, k -> new ForeignKey(fkName, new ArrayList<>(), target, new ArrayList<>()));
            fk.columns().add(rs.getString(4));
            fk.targetColumns().add(rs.getString(7));
            owners.put(key, tables.get(rs.getString(1) + "." + rs.getString(2)));
        });
        fks.forEach((k, fk) -> owners.get(k).foreignKeys.add(fk));
        jdbc.query("""
                SELECT s.name, o.name, cc.name, cc.definition
                FROM sys.check_constraints cc JOIN sys.objects o ON o.object_id = cc.parent_object_id JOIN sys.schemas s ON s.schema_id = o.schema_id
                WHERE s.name <> 'dbo'""", rs -> {
            tables.get(rs.getString(1) + "." + rs.getString(2)).checks.put(rs.getString(3), rs.getString(4));
        });
        return tables;
    }

    private static String type(String name, int maxLength, int precision, int scale) {
        return switch (name) {
            case "nvarchar", "nchar" -> name + "(" + (maxLength < 0 ? "max" : String.valueOf(maxLength / 2)) + ")";
            case "varchar", "char", "varbinary", "binary" -> name + "(" + (maxLength < 0 ? "max" : String.valueOf(maxLength)) + ")";
            case "decimal", "numeric" -> name + "(" + precision + "," + scale + ")";
            case "datetime2", "time", "datetimeoffset" -> name + "(" + scale + ")";
            default -> name;
        };
    }

    // ---------------------------------------------------------------- comments in the migrations

    /** Descriptions from the migration scripts: the comment lines just above CREATE TABLE, and a column's trailing comment. */
    static final class Notes {
        final Map<String, String> tables = new HashMap<>();
        final Map<String, String> columns = new HashMap<>();
        final Map<String, String> createdIn = new HashMap<>();
        final List<String[]> scripts = new ArrayList<>();

        private static final Pattern CREATE = Pattern.compile("(?i)^\\s*CREATE\\s+(?:TABLE|VIEW)\\s+([a-z_]+)\\.([a-z_0-9]+)");
        private static final Pattern ALTER_ADD = Pattern.compile("(?i)^\\s*ALTER\\s+TABLE\\s+([a-z_]+)\\.\\[?([a-z_0-9]+)]?\\s+ADD\\s+([a-z_0-9]+)\\s");
        private static final Pattern COLUMN = Pattern.compile("(?i)^\\s+([a-z_][a-z_0-9]*)\\s+[A-Z].*?--\\s*(.+)$");

        Notes(Path dir) throws IOException {
            List<Path> files;
            try (var s = Files.list(dir)) {
                files = s.filter(p -> p.getFileName().toString().endsWith(".sql")).sorted((a, b) -> version(a).compareTo(version(b))).toList();
            }
            for (var file : files) {
                var name = file.getFileName().toString();
                var lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                var purpose = new StringBuilder();
                for (var l : lines) {
                    if (!l.startsWith("--")) {
                        break;
                    }
                    purpose.append(purpose.isEmpty() ? "" : " ").append(l.substring(2).trim());
                }
                scripts.add(new String[] {name, purpose.toString()});
                String current = null;
                for (int i = 0; i < lines.size(); i++) {
                    var line = lines.get(i);
                    var create = CREATE.matcher(line);
                    if (create.find()) {
                        current = create.group(1) + "." + create.group(2);
                        createdIn.putIfAbsent(current, name);
                        var comment = new ArrayList<String>();
                        for (int j = i - 1; j >= 0 && lines.get(j).trim().startsWith("--"); j--) {
                            comment.addFirst(lines.get(j).trim().substring(2).trim());
                        }
                        if (!comment.isEmpty()) {
                            tables.putIfAbsent(current, String.join(" ", comment));
                        }
                        continue;
                    }
                    var add = ALTER_ADD.matcher(line);
                    if (add.find()) {
                        var c = line.indexOf("--");
                        if (c > 0) {
                            columns.putIfAbsent(add.group(1) + "." + add.group(2) + "." + add.group(3), line.substring(c + 2).trim());
                        }
                        continue;
                    }
                    if (line.startsWith(");") || line.startsWith(")") && line.trim().endsWith(";")) {
                        current = null;
                        continue;
                    }
                    if (current != null) {
                        var col = COLUMN.matcher(line);
                        if (col.find()) {
                            columns.putIfAbsent(current + "." + col.group(1), col.group(2).trim());
                        }
                    }
                }
            }
        }

        private static final Pattern ENTITY_TABLE = Pattern.compile(
                "/\\*\\*((?:(?!\\*/).)*)\\*/\\s*(?:@[A-Za-z]+(?:\\([^)]*\\))?\\s*)*@Table\\(name = \"([a-z_0-9]+)\", schema = \"([a-z_]+)\"", Pattern.DOTALL);
        private static final Pattern ENTITY_ANY = Pattern.compile("@Table\\(name = \"([a-z_0-9]+)\", schema = \"([a-z_]+)\"");
        private static final Pattern ENTITY_FIELD = Pattern.compile(
                "/\\*\\*((?:(?!\\*/).)*)\\*/\\s*(?:@[A-Za-z]+(?:\\([^)]*\\))?\\s*)*?@(?:Join)?Column\\(name = \"([a-z_0-9]+)\"", Pattern.DOTALL);

        /** Adds the Javadoc of JPA entities: the class's for its table, a field's for its column (migration comments win). */
        void entities(Path sources) throws IOException {
            List<Path> files;
            try (var s = Files.walk(sources)) {
                files = s.filter(p -> p.toString().endsWith(".java")).sorted().toList();
            }
            for (var file : files) {
                var src = Files.readString(file, StandardCharsets.UTF_8);
                var any = ENTITY_ANY.matcher(src);
                if (!any.find()) {
                    continue;
                }
                var table = any.group(2) + "." + any.group(1);
                var t = ENTITY_TABLE.matcher(src);
                if (t.find()) {
                    tables.putIfAbsent(table, javadoc(t.group(1)));
                }
                var f = ENTITY_FIELD.matcher(src);
                while (f.find()) {
                    columns.putIfAbsent(table + "." + f.group(2), javadoc(f.group(1)));
                }
            }
        }

        private static String javadoc(String raw) {
            var text = raw.lines().map(l -> l.replaceFirst("^\\s*\\*\\s?", "").trim()).filter(l -> !l.isEmpty())
                    .collect(Collectors.joining(" "));
            text = text.replaceAll("\\{@(?:code|link|linkplain|value) #?([^}]*)}", "$1").replaceAll("<[^>]+>", "");
            var tag = text.indexOf(" @");
            return (tag > 0 ? text.substring(0, tag) : text).trim();
        }

        private static String version(Path p) {
            var v = p.getFileName().toString().substring(1, p.getFileName().toString().indexOf("__")).split("_");
            return String.format("%04d.%04d", Integer.parseInt(v[0]), Integer.parseInt(v[1]));
        }
    }

    // ---------------------------------------------------------------- documents

    private static String index(Map<String, Table> tables) {
        var sb = new StringBuilder("""
                # Technical documents generated from the database

                Generated by `SchemaDocsIT` from the schema the Flyway migrations build on SQL Server, so they always match the
                code. The test fails when they fall behind; regenerate with
                `./mvnw verify -Dit.test=SchemaDocsIT -Dfas.docs.write=true` (in `backend`). Descriptions come from the comments
                in the migration scripts.

                - [Migration history](migrations.md): every script in order, with its purpose (MP 23-14).
                - [UML diagrams](uml/README.md): architecture, components, classes, use cases, activities, sequences, states,
                  deployment and data flow
                - [Report catalogue](reports.md) and [source-to-report lineage](lineage.md), generated by
                  `docs/phase0/tools/reports.py`
                - [Roles and permissions](roles-and-permissions.md), [settings](settings.md) and [workflows](workflows.md) as a new
                  installation has them, from a database freshly migrated for the purpose (no test data).
                - The API specification is `frontend/src/api/openapi.json`, exported by `OpenApiSpecIT` (MP 23-13).

                | Schema | Module | Tables | Views | Data dictionary | ERD |
                |---|---|---|---|---|---|
                """);
        for (var e : MODULES.entrySet()) {
            var own = tables.values().stream().filter(t -> t.schema.equals(e.getKey())).toList();
            if (own.isEmpty()) {
                continue;
            }
            sb.append("| `").append(e.getKey()).append("` | ").append(e.getValue()).append(" | ").append(own.stream().filter(t -> !t.view).count())
                    .append(" | ").append(own.stream().filter(t -> t.view).count()).append(" | [").append(e.getKey()).append("](data-dictionary/")
                    .append(e.getKey()).append(".md) | [").append(e.getKey()).append("](erd/").append(e.getKey()).append(".md) |\n");
        }
        sb.append("\n").append(tables.values().stream().filter(t -> !t.view).count()).append(" tables, ")
                .append(tables.values().stream().filter(t -> t.view).count()).append(" views, ")
                .append(tables.values().stream().mapToInt(t -> t.columns.size()).sum()).append(" columns.\n");
        return sb.toString();
    }

    private static String dictionary(String schema, List<Table> own, Notes notes) {
        var sb = new StringBuilder("# Data dictionary: ").append(MODULES.get(schema)).append(" (`").append(schema).append("`)\n\n")
                .append("Generated by `SchemaDocsIT`; do not edit. Back to the [index](../README.md); see also the [ERD](../erd/")
                .append(schema).append(".md).\n\n");
        for (var t : own) {
            sb.append("## ").append(t.qualified()).append(t.view ? " (view)" : "").append("\n\n");
            var note = notes.tables.get(t.qualified());
            if (note != null) {
                sb.append(note).append("\n\n");
            }
            if (notes.createdIn.containsKey(t.qualified())) {
                sb.append("Created in `").append(notes.createdIn.get(t.qualified())).append("`.\n\n");
            }
            var fkByColumn = new HashMap<String, String>();
            t.foreignKeys.forEach(fk -> {
                if (fk.columns().size() == 1) {
                    fkByColumn.put(fk.columns().getFirst(), fk.target() + "." + fk.targetColumns().getFirst());
                }
            });
            sb.append("| Column | Type | Null | Key | Description |\n|---|---|---|---|---|\n");
            for (var c : t.columns) {
                var key = new ArrayList<String>();
                if (t.primaryKey.contains(c.name())) {
                    key.add("PK");
                }
                if (fkByColumn.containsKey(c.name())) {
                    key.add("FK → `" + fkByColumn.get(c.name()) + "`");
                }
                var desc = new ArrayList<String>();
                var cn = notes.columns.get(t.qualified() + "." + c.name());
                if (cn != null) {
                    desc.add(cn);
                } else if (conventional(c, fkByColumn) != null) {
                    desc.add(conventional(c, fkByColumn));
                }
                var allowed = allowed(c.name(), t.checks.values());
                if (allowed != null) {
                    desc.add("Allowed values: " + allowed);
                }
                if (c.identity() && !c.name().equals("id")) {
                    desc.add("identity");
                }
                if (c.defaultValue() != null) {
                    desc.add("default `" + c.defaultValue() + "`");
                }
                sb.append("| `").append(c.name()).append("` | ").append(c.type()).append(" | ").append(c.nullable() ? "yes" : "no").append(" | ")
                        .append(String.join(", ", key)).append(" | ").append(cell(String.join("; ", desc))).append(" |\n");
            }
            sb.append("\n");
            var rules = new ArrayList<String>();
            t.foreignKeys.stream().filter(fk -> fk.columns().size() > 1).forEach(fk -> rules.add("FK " + fk.name() + ": (" + String.join(", ",
                    fk.columns()) + ") → `" + fk.target() + "` (" + String.join(", ", fk.targetColumns()) + ")"));
            t.uniques.forEach(u -> rules.add(cell(u)));
            t.checks.forEach((n, d) -> rules.add("check " + n + ": `" + cell(d) + "`"));
            t.indexes.forEach(i -> rules.add("index " + cell(i)));
            if (!rules.isEmpty()) {
                rules.forEach(r -> sb.append("- ").append(r).append("\n"));
                sb.append("\n");
            }
        }
        return sb.toString();
    }

    /** Descriptions for the columns every table shares by convention. */
    private static String conventional(Column c, Map<String, String> fks) {
        var n = c.name();
        if (n.equals("id") && c.identity()) {
            return "Internal key; never shown on screen or sent outside the database.";
        }
        if (n.equals("public_id")) {
            return "Identifier used by the API, the screens and links.";
        }
        if (n.equals("row_version")) {
            return "Optimistic-lock version: a change made from an older copy of the row is refused.";
        }
        if (n.equals("created_at")) {
            return "When the row was created.";
        }
        if (n.equals("updated_at")) {
            return "When the row was last changed.";
        }
        if (n.equals("reason")) {
            return "Reason or authority given by the user.";
        }
        if (n.endsWith("_by") && (c.type().equals("bigint") || "iam.fas_user.id".equals(fks.get(n)))) {
            return "User who " + words(n.substring(0, n.length() - 3)) + " it.";
        }
        if (n.endsWith("_at") && c.type().startsWith("datetime")) {
            var what = words(n.substring(0, n.length() - 3));
            return what.endsWith("ed") || what.endsWith(" used") ? "When it was " + what + "."
                    : what.endsWith("s") ? "When it " + what + "." : "Time of " + what + ".";
        }
        if (n.equals("org_unit_id") || n.equals("fund_code")) {
            return n.equals("fund_code") ? "Fund the row belongs to." : "Organization unit the row belongs to.";
        }
        return null;
    }

    private static String words(String snake) {
        return snake.replace('_', ' ');
    }

    private static final Pattern CHECK_VALUE = Pattern.compile("\\[([a-z_0-9]+)]=N?'([^']*)'");

    /** The values a column-level check allows, when it is a plain list such as ([status]='A' OR [status]='B'). */
    private static String allowed(String column, java.util.Collection<String> checks) {
        for (var d : checks) {
            var m = CHECK_VALUE.matcher(d);
            var values = new TreeSet<String>();
            var onlyThis = true;
            while (m.find()) {
                if (!m.group(1).equals(column)) {
                    onlyThis = false;
                }
                values.add(m.group(2));
            }
            var rest = CHECK_VALUE.matcher(d).replaceAll("").replaceAll("(?i)\\bOR\\b|[()\\s]", "");
            if (onlyThis && !values.isEmpty() && rest.isEmpty()) {
                return String.join(", ", values);
            }
        }
        return null;
    }

    private static String cell(String s) {
        return s.replace("|", "\\|").replace("\n", " ");
    }

    private static String entity(String qualified) {
        return qualified.replace('.', '_');
    }

    private static String erd(String schema, List<Table> own, Map<String, Table> all) {
        var sb = new StringBuilder("# ERD: ").append(MODULES.get(schema)).append(" (`").append(schema).append("`)\n\n")
                .append("Generated by `SchemaDocsIT`; do not edit. Keys and references only; every column is in the [data dictionary](../data-dictionary/")
                .append(schema).append(".md). Tables of other modules appear with their key only.\n\n```mermaid\nerDiagram\n");
        var outside = new TreeSet<String>();
        for (var t : own) {
            if (t.view) {
                continue;
            }
            var fkCols = t.foreignKeys.stream().flatMap(fk -> fk.columns().stream()).collect(Collectors.toSet());
            sb.append("    ").append(entity(t.qualified())).append(" {\n");
            for (var c : t.columns) {
                var pk = t.primaryKey.contains(c.name());
                var fk = fkCols.contains(c.name());
                if (pk || fk || c.name().equals("public_id")) {
                    sb.append("        ").append(c.type().replaceAll("[^a-z0-9]", "_").replaceAll("_+$", "")).append(" ").append(c.name())
                            .append(pk && fk ? " PK,FK" : pk ? " PK" : fk ? " FK" : " UK").append("\n");
                }
            }
            sb.append("    }\n");
            for (var fk : t.foreignKeys) {
                if (!fk.target().startsWith(schema + ".")) {
                    outside.add(fk.target());
                }
            }
        }
        for (var o : outside) {
            var t = all.get(o);
            sb.append("    ").append(entity(o)).append(" {\n");
            for (var c : t.columns) {
                if (t.primaryKey.contains(c.name())) {
                    sb.append("        ").append(c.type().replaceAll("[^a-z0-9]", "_").replaceAll("_+$", "")).append(" ").append(c.name()).append(" PK\n");
                }
            }
            sb.append("    }\n");
        }
        for (var t : own) {
            for (var fk : t.foreignKeys) {
                var optional = fk.columns().stream().allMatch(n -> t.columns.stream().anyMatch(c -> c.name().equals(n) && c.nullable()));
                sb.append("    ").append(entity(fk.target())).append(optional ? " |o--o{ " : " ||--o{ ").append(entity(t.qualified()))
                        .append(" : \"").append(String.join(", ", fk.columns())).append("\"\n");
            }
        }
        return sb.append("```\n").toString();
    }

    /**
     * The roles, permissions, segregation-of-duties rules, settings and workflows of a new installation, read from a
     * database migrated just for this (the shared test database holds other tests' data).
     */
    private Map<String, String> catalogues() {
        var name = "fas_docs";
        jdbc.execute("IF DB_ID('" + name + "') IS NOT NULL BEGIN ALTER DATABASE " + name + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE "
                + name + " END");
        jdbc.execute("CREATE DATABASE " + name);
        var url = SQL_SERVER.getJdbcUrl() + ";databaseName=" + name;
        var ds = new org.springframework.jdbc.datasource.DriverManagerDataSource(url, SQL_SERVER.getUsername(), SQL_SERVER.getPassword());
        try {
            org.flywaydb.core.Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
            var db = new JdbcTemplate(ds);
            var out = new TreeMap<String, String>();
            out.put("roles-and-permissions.md", roles(db));
            out.put("settings.md", settings(db));
            out.put("uml/use-cases.md", useCases(db));
            out.put("uml/workflow-activities.md", workflowActivities(db));
            out.put("workflows.md", workflows(db));
            return out;
        } finally {
            jdbc.execute("ALTER DATABASE " + name + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE " + name);
        }
    }

    private static String roles(JdbcTemplate db) {
        var sb = new StringBuilder("""
                # Roles and permissions (MP 23-26)

                Generated by `SchemaDocsIT` from a newly migrated database; do not edit. Security administrators grant roles
                to users (Administration › Users and access); a grant to oneself or a grant that breaks a segregation-of-duties rule is
                refused. Roles are PCSO's to adjust: this is what a new installation starts with.

                ## Roles

                | Role | Name | What it is for | Permissions |
                |---|---|---|---|
                """);
        var perms = new TreeMap<String, List<String>>();
        db.query("SELECT r.code, rp.permission_code FROM iam.role r JOIN iam.role_permission rp ON rp.role_id = r.id ORDER BY r.code, rp.permission_code",
                rs -> {
                    perms.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
                });
        db.query("SELECT code, name, description FROM iam.role WHERE active = 1 ORDER BY code", rs -> {
            var p = perms.getOrDefault(rs.getString(1), List.of());
            sb.append("| `").append(rs.getString(1)).append("` | ").append(cell(rs.getString(2))).append(" | ").append(cell(nz(rs.getString(3))))
                    .append(" | ").append(p.stream().map(x -> "`" + x + "`").collect(Collectors.joining(", "))).append(" |\n");
        });
        sb.append("\n## Segregation of duties\n\nA user may not hold both roles of a pair.\n\n| Rule | Role | Conflicts with | Why |\n|---|---|---|---|\n");
        db.query("""
                SELECT s.rule_code, a.code, b.code, s.description FROM iam.sod_conflict s JOIN iam.role a ON a.id = s.role_a_id
                JOIN iam.role b ON b.id = s.role_b_id ORDER BY s.rule_code, a.code, b.code""", rs -> {
            sb.append("| ").append(rs.getString(1)).append(" | `").append(rs.getString(2)).append("` | `").append(rs.getString(3)).append("` | ")
                    .append(cell(nz(rs.getString(4)))).append(" |\n");
        });
        sb.append("\n## Permissions\n\n| Permission | Module | Allows |\n|---|---|---|\n");
        db.query("SELECT code, module, description FROM iam.permission ORDER BY module, code", rs -> {
            sb.append("| `").append(rs.getString(1)).append("` | ").append(rs.getString(2)).append(" | ").append(cell(nz(rs.getString(3)))).append(" |\n");
        });
        return sb.toString();
    }

    private static String settings(JdbcTemplate db) {
        var sb = new StringBuilder("""
                # Settings (MP 2.1-04, 23-26)

                Generated by `SchemaDocsIT` from a newly migrated database; do not edit. PCSO's policies, rates, limits,
                account mappings, formats and thresholds are settings, never code. A new installation has the keys but no
                values: each value is proposed by a configuration maker, approved by a different configuration approver, and
                applies from its effective date (Administration › Configuration). Until a needed value is approved, the function
                that uses it refuses with a message naming the setting.

                | Setting | Type | Scope | What it holds |
                |---|---|---|---|
                """);
        db.query("SELECT config_key, value_type, scope_type, description FROM cfg.config_key ORDER BY config_key", rs -> {
            sb.append("| `").append(rs.getString(1)).append("` | ").append(rs.getString(2)).append(" | ").append(rs.getString(3)).append(" | ")
                    .append(cell(nz(rs.getString(4)))).append(" |\n");
        });
        var values = db.queryForObject("SELECT COUNT(*) FROM cfg.config_version", Integer.class);
        return sb.append("\nValues approved by the migrations themselves: ").append(values).append(".\n").toString();
    }

    private static String workflows(JdbcTemplate db) {
        var sb = new StringBuilder("""
                # Workflows (MP 23-26)

                Generated by `SchemaDocsIT` from a newly migrated database; do not edit. Each kind of document is approved
                through its workflow. A step is taken by a holder of its permission (never the document's maker), optionally
                only above an amount or for one fund, and escalates after its time limit. PCSO changes the steps by proposing
                a new effective-dated version, which is itself approved; documents keep the version they started with.

                | Document type | Workflow | Steps (version in force) |
                |---|---|---|
                """);
        db.query("""
                SELECT d.document_type, d.name,
                       (SELECT STRING_AGG(CONCAT(s.step_no, '. ', s.name, ' (', s.approver_permission,
                               CASE WHEN s.min_amount IS NOT NULL THEN CONCAT(', from ', FORMAT(s.min_amount, 'N2')) ELSE '' END,
                               CASE WHEN s.fund_code IS NOT NULL THEN CONCAT(', fund ', s.fund_code) ELSE '' END,
                               CASE WHEN s.sla_hours IS NOT NULL THEN CONCAT(', ', s.sla_hours, ' h') ELSE '' END, ')'), '; ')
                               WITHIN GROUP (ORDER BY s.step_no)
                        FROM wf.workflow_step s WHERE s.version_id = (SELECT TOP 1 v.id FROM wf.workflow_version v
                             WHERE v.definition_id = d.id AND v.status = 'APPROVED' ORDER BY v.effective_from DESC, v.version_no DESC))
                FROM wf.workflow_definition d ORDER BY d.document_type""", rs -> {
            sb.append("| `").append(rs.getString(1)).append("` | ").append(cell(rs.getString(2))).append(" | ")
                    .append(rs.getString(3) == null ? "none in force: PCSO to define" : cell(rs.getString(3).replace("`", "")))
                    .append(" |\n");
        });
        return sb.toString();
    }

    /** Mermaid text in a node label: no quotes or brackets that would end it. */
    private static String node(String s) {
        return nz(s).replace("\"", "'").replace("[", "(").replace("]", ")").replace("{", "(").replace("}", ")").replace("|", "/");
    }

    private static String useCases(JdbcTemplate db) {
        var sb = new StringBuilder("""
                # Use case diagrams (MP 23-04)

                Generated by `SchemaDocsIT` from a newly migrated database; do not edit. For each module, the roles of a new
                installation (left) and what each may do there (right): one use case per permission, in the words of the
                permission catalogue. A user may do what their granted roles allow; approvals also need the workflow step's
                permission and never the document's own maker. PCSO may change the roles, so this is the starting point, not a
                fixed rule; the full matrix is in [roles and permissions](../roles-and-permissions.md).
                """);
        record Grant(String module, String permission, String description, String role, String roleName) {}
        var grants = db.query("""
                SELECT p.module, p.code, p.description, r.code, r.name FROM iam.permission p
                JOIN iam.role_permission rp ON rp.permission_code = p.code JOIN iam.role r ON r.id = rp.role_id AND r.active = 1
                ORDER BY p.module, p.code, r.code""", (rs, n) -> new Grant(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
        var byModule = new TreeMap<String, List<Grant>>();
        grants.forEach(g -> byModule.computeIfAbsent(g.module(), k -> new ArrayList<>()).add(g));
        for (var e : byModule.entrySet()) {
            sb.append("\n## ").append(words(e.getKey())).append("\n\n```mermaid\nflowchart LR\n");
            var roles = new TreeMap<String, String>();
            var cases = new LinkedHashMap<String, String>();
            for (var g : e.getValue()) {
                roles.put(g.role(), g.roleName());
                cases.putIfAbsent(g.permission(), g.description());
            }
            var ids = new HashMap<String, String>();
            var i = 0;
            for (var c : cases.entrySet()) {
                ids.put(c.getKey(), "u" + i++);
            }
            sb.append("  subgraph actors[Roles]\n    direction TB\n");
            roles.forEach((code, name) -> sb.append("    ").append(code).append("([\"").append(node(name)).append("\"])\n"));
            sb.append("  end\n  subgraph cases[\"").append(node(words(e.getKey()))).append("\"]\n    direction TB\n");
            cases.forEach((code, d) -> sb.append("    ").append(ids.get(code)).append("(\"").append(node(d)).append("\")\n"));
            sb.append("  end\n");
            for (var g : e.getValue()) {
                sb.append("  ").append(g.role()).append(" --- ").append(ids.get(g.permission())).append('\n');
            }
            sb.append("```\n");
        }
        return sb.toString();
    }

    private static String workflowActivities(JdbcTemplate db) {
        var sb = new StringBuilder("""
                # Approval activity diagrams (MP 23-07)

                Generated by `SchemaDocsIT` from a newly migrated database; do not edit. How each kind of document moves through
                its approval workflow in a new installation. At each step a holder of the step's permission, who is not the
                document's maker, approves, rejects or returns it for correction; a step with an amount applies only to
                documents of at least that amount, and a step with a time limit escalates to the escalation permission when
                the limit passes. Approval of the last step hands the document back to its module, which posts or releases it.
                A workflow with no steps in force waits for PCSO to define them (Administration › Workflows).
                """);
        record Step(String type, String workflow, Integer no, String name, String permission, java.math.BigDecimal min, String fund, Integer sla,
                String escalation) {}
        var steps = db.query("""
                SELECT d.document_type, d.name, s.step_no, s.name, s.approver_permission, s.min_amount, s.fund_code, s.sla_hours, s.escalation_permission
                FROM wf.workflow_definition d
                LEFT JOIN wf.workflow_step s ON s.version_id = (SELECT TOP 1 v.id FROM wf.workflow_version v
                     WHERE v.definition_id = d.id AND v.status = 'APPROVED' ORDER BY v.effective_from DESC, v.version_no DESC)
                ORDER BY d.document_type, s.step_no""", (rs, n) -> new Step(rs.getString(1), rs.getString(2), (Integer) rs.getObject(3), rs.getString(4),
                rs.getString(5), rs.getBigDecimal(6), rs.getString(7), (Integer) rs.getObject(8), rs.getString(9)));
        var byType = new LinkedHashMap<String, List<Step>>();
        steps.forEach(st -> byType.computeIfAbsent(st.type(), k -> new ArrayList<>()).add(st));
        for (var e : byType.entrySet()) {
            var list = e.getValue().stream().filter(st -> st.no() != null).toList();
            sb.append("\n## ").append(e.getValue().get(0).workflow()).append(" (`").append(e.getKey()).append("`)\n\n");
            if (list.isEmpty()) {
                sb.append("No steps in force: PCSO to define.\n");
                continue;
            }
            sb.append("```mermaid\nflowchart TD\n  start((Submitted))\n  done([Approved: the module posts or releases it])\n")
                    .append("  rejected([Rejected])\n  returned([Returned to the maker for correction])\n");
            var from = "start";
            var label = "";
            String skip = null; // a gate whose "no" goes to the next step
            for (var st : list) {
                var id = "s" + st.no();
                var entry = st.min() != null ? "g" + st.no() : id;
                sb.append("  ").append(from).append(" -->").append(label).append(' ').append(entry).append('\n');
                if (skip != null) {
                    sb.append("  ").append(skip).append(" -->|no| ").append(entry).append('\n');
                }
                skip = null;
                if (st.min() != null) {
                    sb.append("  ").append(entry).append("{\"Amount at least ").append(String.format("%,.2f", st.min())).append("?\"}\n");
                    sb.append("  ").append(entry).append(" -->|yes| ").append(id).append('\n');
                    skip = entry;
                }
                var detail = new StringBuilder(st.permission());
                if (st.fund() != null) {
                    detail.append(", fund ").append(st.fund());
                }
                if (st.sla() != null) {
                    detail.append(", ").append(st.sla()).append(" h");
                }
                sb.append("  ").append(id).append("[\"").append(st.no()).append(". ").append(node(st.name())).append("<br/>").append(node(detail.toString()))
                        .append("\"]\n");
                sb.append("  ").append(id).append(" -->|reject| rejected\n  ").append(id).append(" -->|return| returned\n");
                if (st.sla() != null) {
                    sb.append("  ").append(id).append(" -.->|after ").append(st.sla()).append(" h: escalated")
                            .append(st.escalation() == null ? "" : " to " + node(st.escalation())).append("| ").append(id).append('\n');
                }
                from = id;
                label = "|approve|";
            }
            sb.append("  ").append(from).append(" -->").append(label).append(" done\n");
            if (skip != null) {
                sb.append("  ").append(skip).append(" -->|no| done\n");
            }
            sb.append("  returned -.->|corrected and resubmitted| start\n```\n");
        }
        return sb.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private String migrations(Notes notes) {
        var applied = new HashMap<String, String>();
        jdbc.query("SELECT script, version FROM dbo.flyway_schema_history WHERE success = 1 AND version IS NOT NULL",
                rs -> {
                    applied.put(rs.getString(1), rs.getString(2));
                });
        var sb = new StringBuilder("""
                # Migration history (MP 23-14)

                Generated by `SchemaDocsIT`; do not edit. The scripts are in `backend/src/main/resources/db/migration`; Flyway
                applies them in version order and they are never edited once released (append-only). Every script below was
                applied to the test database when this document was generated.

                | Version | Script | Purpose |
                |---|---|---|
                """);
        for (var s : notes.scripts) {
            assertThat(applied).as(s[0] + " applied").containsKey(s[0]);
            sb.append("| ").append(applied.get(s[0])).append(" | `").append(s[0]).append("` | ").append(cell(s[1])).append(" |\n");
        }
        return sb.toString();
    }
}
