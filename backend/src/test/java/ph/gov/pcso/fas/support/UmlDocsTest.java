package ph.gov.pcso.fas.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import ph.gov.pcso.fas.FasApplication;

/**
 * Generates the UML deliverables that can be read from the code itself (MP 23-05, 23-11), as Mermaid in
 * {@code docs/technical/uml}: the component diagram of the modules and their dependencies, as Spring Modulith verifies
 * them, and one class diagram per module of the types it publishes to the other modules. Like {@code SchemaDocsIT} the
 * test fails when a diagram falls behind the code; regenerate with {@code ./mvnw test -Dtest=UmlDocsTest -Dfas.docs.write=true}.
 */
@Tag("MP-23-05")
@Tag("MP-23-11")
class UmlDocsTest {

    static final Path DOCS = Path.of("..", "docs", "technical", "uml");
    static final String BASE = FasApplication.class.getPackageName();

    /** Module package → what the diagrams call it, in the order they are listed. */
    static final Map<String, String> NAMES = new LinkedHashMap<>();

    static {
        String[][] m = {{"assistant", "AI assistant"}, {"accounting", "Accounting"}, {"financialreporting", "Financial reporting"}, {"budget", "Budget"},
            {"cashmanagement", "Cash management"}, {"checkmanagement", "Check management"}, {"bankreconciliation", "Bank reconciliation"},
            {"accountspayable", "Accounts payable"}, {"suppliers", "Suppliers"}, {"accountsreceivable", "Accounts receivable"},
            {"revenueallocation", "Revenue allocation"}, {"billing", "Billing and e-invoicing"}, {"procurement", "Procurement"},
            {"inventory", "Inventory"}, {"fixedassets", "Fixed assets and property"}, {"coaaudit", "COA audit findings"}, {"workflow", "Workflow"}, {"imports", "Imports"},
            {"documents", "Documents"}, {"notifications", "Notifications"}, {"integration", "Integration"}, {"identity", "Identity and access"},
            {"organization", "Organization"}, {"systemconfiguration", "System configuration"}, {"audit", "Audit"}, {"operations", "Operations"},
            {"shared", "Shared kernel"}};
        for (var e : m) {
            NAMES.put(e[0], e[1]);
        }
    }

    /** Modules a business module builds on; drawn as one layer so the business dependencies stay readable. */
    static final Set<String> PLATFORM = Set.of("workflow", "imports", "documents", "notifications", "integration", "identity", "organization",
            "systemconfiguration", "audit", "operations", "shared");

    private final ApplicationModules modules = ApplicationModules.of(FasApplication.class, new ph.gov.pcso.fas.DoNotIncludeTestsInAnyBuildFolder());

    @Test
    void theGeneratedDiagramsAreCurrent() throws IOException {
        var all = modules.stream().filter(m -> !m.isRootModule()).sorted(Comparator.comparingInt(m -> order(m.getName()))).toList();
        assertThat(all).as("every module has a name in the diagrams").allMatch(m -> NAMES.containsKey(m.getName()));

        var files = new TreeMap<String, String>();
        files.put("components.md", components(all));
        for (var m : all) {
            files.put("classes/" + m.getName() + ".md", classes(m));
        }

        var write = Boolean.getBoolean("fas.docs.write") || !Files.exists(DOCS.resolve("components.md"));
        for (var f : files.entrySet()) {
            var path = DOCS.resolve(f.getKey());
            if (write) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, f.getValue(), StandardCharsets.UTF_8);
            }
            assertThat(Files.exists(path) ? Files.readString(path, StandardCharsets.UTF_8) : "")
                    .as("docs/technical/uml/" + f.getKey() + " is out of date: rerun with -Dfas.docs.write=true").isEqualTo(f.getValue());
        }
    }

    private static int order(String module) {
        var i = new ArrayList<>(NAMES.keySet()).indexOf(module);
        return i < 0 ? 999 : i;
    }

    private Map<String, Set<String>> dependencies(List<ApplicationModule> all) {
        var deps = new LinkedHashMap<String, Set<String>>();
        for (var m : all) {
            var targets = m.getDirectDependencies(modules).uniqueModules().map(ApplicationModule::getName)
                    .filter(n -> !n.equals(m.getName())).sorted(Comparator.comparingInt(UmlDocsTest::order))
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            deps.put(m.getName(), targets);
        }
        return deps;
    }

    // ---------------------------------------------------------------- component diagram

    private String components(List<ApplicationModule> all) {
        var deps = dependencies(all);
        var sb = new StringBuilder("""
                # Component diagram (MP 23-11)

                Generated by `UmlDocsTest` from the code; do not edit. Each box is a module of the modular monolith; an arrow
                means the module uses the other's published API (its root package or a named interface), never its internals.
                Spring Modulith verifies these boundaries on every build (`ModularityTest`), so this picture cannot drift from
                the code. Every module also uses the shared kernel (money, time, security, reporting extension points); those
                arrows are left out.

                ## Business modules and what they use

                ```mermaid
                flowchart LR
                """);
        sb.append("  subgraph business[Business modules]\n    direction TB\n");
        for (var m : all) {
            if (!PLATFORM.contains(m.getName())) {
                sb.append("    ").append(m.getName()).append("[\"").append(NAMES.get(m.getName())).append("\"]\n");
            }
        }
        sb.append("  end\n  subgraph platform[Platform modules]\n    direction TB\n");
        for (var m : all) {
            if (PLATFORM.contains(m.getName()) && !m.getName().equals("shared")) {
                sb.append("    ").append(m.getName()).append("[\"").append(NAMES.get(m.getName())).append("\"]\n");
            }
        }
        sb.append("  end\n");
        for (var e : deps.entrySet()) {
            if (PLATFORM.contains(e.getKey())) {
                continue;
            }
            for (var t : e.getValue()) {
                if (!PLATFORM.contains(t)) {
                    sb.append("  ").append(e.getKey()).append(" --> ").append(t).append('\n');
                }
            }
        }
        sb.append("```\n\n## Platform modules and what they use\n\n```mermaid\nflowchart LR\n");
        for (var e : deps.entrySet()) {
            if (!PLATFORM.contains(e.getKey()) || e.getKey().equals("shared")) {
                continue;
            }
            sb.append("  ").append(e.getKey()).append("[\"").append(NAMES.get(e.getKey())).append("\"]\n");
            for (var t : e.getValue()) {
                if (!t.equals("shared")) {
                    sb.append("  ").append(e.getKey()).append(" --> ").append(t).append('\n');
                }
            }
        }
        sb.append("```\n\n## Every dependency\n\n| Module | Uses |\n|---|---|\n");
        for (var e : deps.entrySet()) {
            sb.append("| ").append(NAMES.get(e.getKey())).append(" | ")
                    .append(e.getValue().isEmpty() ? "nothing" : e.getValue().stream().map(NAMES::get).collect(Collectors.joining(", "))).append(" |\n");
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- class diagrams

    /** The types a module publishes: public types outside its internal packages. */
    private List<Class<?>> published(ApplicationModule m) {
        var prefix = BASE + "." + m.getName();
        var types = new ArrayList<Class<?>>();
        for (JavaClass c : m.getBasePackage()) {
            var pkg = c.getPackageName();
            if (!(pkg.equals(prefix) || pkg.startsWith(prefix + ".")) || pkg.contains(".internal")) {
                continue;
            }
            Class<?> type;
            try {
                type = c.reflect();
            } catch (RuntimeException | LinkageError e) {
                continue;
            }
            if (Modifier.isPublic(type.getModifiers()) && !type.isAnonymousClass() && !type.isSynthetic() && !type.isAnnotation()
                    && (type.getEnclosingClass() == null || Modifier.isPublic(type.getEnclosingClass().getModifiers()))) {
                types.add(type);
            }
        }
        types.sort(Comparator.comparing(UmlDocsTest::label));
        return types;
    }

    private static String label(Class<?> c) {
        var name = c.getName().substring(c.getPackageName().length() + 1).replace('$', '.');
        var sub = c.getPackageName().replaceFirst("^" + java.util.regex.Pattern.quote(BASE) + "\\.[a-z]+\\.?", "");
        return sub.isEmpty() ? name : sub + "." + name;
    }

    private static String id(Class<?> c) {
        return label(c).replace('.', '_');
    }

    private String classes(ApplicationModule m) {
        var types = published(m);
        var mine = new LinkedHashSet<>(types);
        var sb = new StringBuilder("# ").append(NAMES.get(m.getName())).append(": published types (MP 23-05)\n\n")
                .append("Generated by `UmlDocsTest` from the code; do not edit. These are the types the module offers the others, in `")
                .append(BASE).append('.').append(m.getName()).append("` outside its `internal` packages: other modules may use only these. ")
                .append("Its entities, services and controllers are internal; its tables are in the ERD and data dictionary of its schema.\n\n");
        if (types.isEmpty()) {
            return sb.append("The module publishes no types: other modules do not call it.\n").toString();
        }
        sb.append("```mermaid\nclassDiagram\n  direction LR\n");
        var links = new java.util.TreeSet<String>(); // reflection gives members in no fixed order
        for (var t : types) {
            sb.append("  class ").append(id(t)).append("[\"").append(label(t)).append("\"] {\n");
            var stereotype = t.isInterface() ? "interface" : t.isRecord() ? "record" : t.isEnum() ? "enumeration" : null;
            if (stereotype != null) {
                sb.append("    <<").append(stereotype).append(">>\n");
            }
            for (var member : members(t)) {
                sb.append("    ").append(member).append('\n');
            }
            sb.append("  }\n");
            if (t.getEnclosingClass() != null && mine.contains(t.getEnclosingClass())) {
                links.add("  " + id(t.getEnclosingClass()) + " *-- " + id(t));
            }
            for (var used : uses(t)) {
                if (mine.contains(used) && used != t && used.getEnclosingClass() != t) {
                    links.add("  " + id(t) + " --> " + id(used));
                }
            }
        }
        links.forEach(l -> sb.append(l).append('\n'));
        return sb.append("```\n").toString();
    }

    private static List<String> members(Class<?> t) {
        var out = new ArrayList<String>();
        if (t.isEnum()) {
            Arrays.stream(t.getEnumConstants()).map(Object::toString).forEach(out::add);
            return out;
        }
        if (t.isRecord()) {
            for (var c : t.getRecordComponents()) {
                out.add("+" + type(c.getGenericType()) + " " + c.getName());
            }
            return out;
        }
        for (var f : Arrays.stream(t.getDeclaredFields()).sorted(Comparator.comparing(java.lang.reflect.Field::getName)).toList()) {
            if (Modifier.isPublic(f.getModifiers()) && Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) {
                out.add("+" + f.getName() + "$");
            }
        }
        var methods = Arrays.stream(t.getDeclaredMethods())
                .filter(x -> Modifier.isPublic(x.getModifiers()) && !x.isSynthetic() && !x.isBridge() && !x.getName().contains("lambda"))
                .sorted(Comparator.comparing(Method::getName).thenComparingInt(Method::getParameterCount)
                        .thenComparing(m -> Arrays.toString(m.getGenericParameterTypes()))).toList();
        for (var x : methods) {
            var params = Arrays.stream(x.getGenericParameterTypes()).map(UmlDocsTest::type).collect(Collectors.joining(", "));
            out.add("+" + x.getName() + "(" + params + ") " + type(x.getGenericReturnType()) + (Modifier.isStatic(x.getModifiers()) ? "$" : ""));
        }
        return out;
    }

    /** The other types a type's members mention (record components and public method signatures). */
    private static Set<Class<?>> uses(Class<?> t) {
        var out = new LinkedHashSet<Class<?>>();
        if (t.isRecord()) {
            for (var c : t.getRecordComponents()) {
                collect(c.getGenericType(), out);
            }
        } else if (!t.isEnum()) {
            for (var x : Arrays.stream(t.getDeclaredMethods()).sorted(Comparator.comparing(Method::toGenericString)).toList()) {
                if (Modifier.isPublic(x.getModifiers()) && !x.isSynthetic()) {
                    collect(x.getGenericReturnType(), out);
                    for (var p : x.getGenericParameterTypes()) {
                        collect(p, out);
                    }
                }
            }
        }
        return out;
    }

    private static void collect(Type type, Set<Class<?>> out) {
        if (type instanceof Class<?> c) {
            out.add(c.isArray() ? c.getComponentType() : c);
        } else if (type instanceof ParameterizedType p) {
            collect(p.getRawType(), out);
            for (var a : p.getActualTypeArguments()) {
                collect(a, out);
            }
        } else if (type instanceof WildcardType w) {
            for (var b : w.getUpperBounds()) {
                collect(b, out);
            }
        }
    }

    /** A type as Mermaid shows it: simple names, generics with tildes (Mermaid's notation). */
    private static String type(Type type) {
        if (type instanceof Class<?> c) {
            return c.isArray() ? type(c.getComponentType()) + "[]" : c.getSimpleName();
        }
        if (type instanceof ParameterizedType p) {
            return type(p.getRawType()) + "~" + Arrays.stream(p.getActualTypeArguments()).map(UmlDocsTest::type).collect(Collectors.joining(",")) + "~";
        }
        if (type instanceof WildcardType w) {
            return w.getUpperBounds().length > 0 && w.getUpperBounds()[0] != Object.class ? type(w.getUpperBounds()[0]) : "?";
        }
        if (type instanceof TypeVariable<?> v) {
            return v.getName();
        }
        return type.getTypeName();
    }
}
