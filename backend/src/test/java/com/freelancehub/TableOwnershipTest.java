package com.freelancehub;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Règle de propriété des tables (risque R-02, 2.1 § 11 ; 2.3 § 2) : un module n'écrit que ses propres tables, et ne lit
 * (ou ne verrouille) celles d'un autre module que sur une liste blanche justifiée. ArchUnit ne voit pas le SQL, qui vit
 * dans des chaînes : ce test lit les sources Java de chaque module, en extrait les littéraux (chaînes et blocs de texte,
 * commentaires exclus) et y repère les identifiants de tables (entre guillemets, héritage Prisma) et de vues.
 * <ul>
 *   <li>Propriétaires : 2.3 § 2 et les migrations (depuis V12, le module est dans le nom du fichier) ; toute table ou vue
 *       créée par une migration doit avoir un propriétaire ici ;</li>
 *   <li>écriture ({@code INSERT}, {@code UPDATE}, {@code DELETE}, {@code MERGE}, {@code TRUNCATE}, DDL) dans la table
 *       d'un autre module : toujours refusée ; dans une vue : refusée, même à son propriétaire (reporting en lecture seule) ;</li>
 *   <li>lecture d'une table d'un autre module : seulement sur {@link #ALLOWLIST}, avec une raison et une référence ;
 *       verrou de ligne ({@code FOR UPDATE}, {@code FOR SHARE}, {@code LOCK}) : seulement si l'entrée le prévoit ;</li>
 *   <li>nom de table construit hors du littéral (concaténation, {@code %s}) : refusé, la règle ne pourrait pas le voir.</li>
 * </ul>
 */
class TableOwnershipTest {

    static final Path SOURCES = Path.of("src/main/java/com/freelancehub");
    static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
    static final Path REPOSITORY = Path.of("..");

    /** Module propriétaire de chaque table et vue (noms entre guillemets : casse conservée ; sinon en minuscules). */
    static final Map<String, String> OWNERS = Map.ofEntries(
            entry("\"User\"", "identity"),
            entry("\"Holiday\"", "calendar"),
            entry("\"Freelancer\"", "referential"),
            entry("\"Mission\"", "referential"),
            entry("\"PurchaseOrder\"", "referential"),
            entry("\"Contract\"", "referential"),
            entry("\"FreelancerDocument\"", "compliance"),
            entry("\"Signature\"", "compliance"),
            entry("\"Absence\"", "absence"),
            entry("\"Timesheet\"", "timesheet"),
            entry("\"TimesheetDay\"", "timesheet"),
            entry("\"AuditLog\"", "audit"),
            entry("\"ReminderLog\"", "notification"),
            entry("shedlock", "notification"),             // V14__notification_shedlock.sql
            entry("\"RateLimit\"", "platform"),
            entry("event_publication", "platform"),        // V12__platform_event_publication.sql (Spring Modulith)
            entry("reporting_po_consumption", "reporting"),       // V13__reporting_read_views.sql
            entry("reporting_contract_submissions", "reporting"),
            entry("reporting_freelancer_documents", "reporting"),
            entry("reporting_missions", "reporting"),             // V15__reporting_dashboard_views.sql
            entry("reporting_purchase_orders", "reporting"),
            entry("reporting_contracts", "reporting"),
            entry("reporting_freelancers", "reporting"),
            entry("reporting_timesheets", "reporting"));

    enum Access { READ, LOCK, WRITE }

    /** Lecture admise d'une table d'un autre module ; {@code locks} : verrou de ligne admis en plus. */
    record Allowed(String module, String table, boolean locks, String reason, String doc) {}

    private static final String README = "backend/README.md";

    /** Écarts documentés dans {@code backend/README.md} (section « Tables lues par un autre module (R-02) »). */
    static final List<Allowed> ALLOWLIST = List.of(
            new Allowed("identity", "\"Freelancer\"", false,
                    "Fiche freelance du compte (CurrentUser.freelancerId), relue à chaque requête : referential dépend "
                            + "d'identity, l'appel inverse créerait un cycle (ADR-0024)", README),
            new Allowed("referential", "\"User\"", false,
                    "Noms et e-mails des comptes (portefeuille, fiche, managers, destinataires des avis) et règle des "
                            + "comptes inactifs de la rétention : jointures reprises de Prisma", README),
            new Allowed("referential", "reporting_po_consumption", false,
                    "Consommation des BC : vue V13 plutôt que la table Timesheet (pas de cycle avec timesheet)", README),
            new Allowed("referential", "reporting_contract_submissions", false,
                    "Gel des taux et fin anticipée d'un contrat : vue V13 plutôt que la table Timesheet", README),
            new Allowed("referential", "reporting_freelancer_documents", false,
                    "État des pièces : vue V13, sans clé de stockage, plutôt que la table FreelancerDocument", README),
            new Allowed("timesheet", "\"Freelancer\"", false,
                    "Instantané scellé, éditeur, file et revue : périmètre et noms, jointures reprises de Prisma", README),
            new Allowed("timesheet", "\"User\"", false,
                    "Noms du freelance, du manager et du validateur (instantané, file), e-mail du manager (avis de "
                            + "soumission), auteurs de l'historique", README),
            new Allowed("timesheet", "\"Mission\"", false,
                    "Mission et manager du BC : périmètre du manager, instantané, avis", README),
            new Allowed("timesheet", "\"PurchaseOrder\"", true,
                    "BC du CRA (instantané, budget, périmètre) ; ligne verrouillée à la soumission pour sérialiser les "
                            + "soumissions d'un même BC, comme cra/actions.ts", README),
            new Allowed("timesheet", "\"Contract\"", true,
                    "Taux relus sous verrou du contrat à la soumission puis figés dans le CRA, comme cra/actions.ts ; "
                            + "instantané", README),
            new Allowed("timesheet", "\"Signature\"", false,
                    "Clé de la signature courante dans la requête du document, pour un CRA sans signature figée", README),
            new Allowed("timesheet", "\"AuditLog\"", false,
                    "Historique du CRA sur la page de revue (décisions, auteurs), même requête que Next.js ; audit "
                            + "n'expose pas de lecture par objet", README),
            new Allowed("absence", "\"Freelancer\"", false,
                    "Titulaire (compte) de l'absence à annuler : un freelance n'annule que les siennes", README),
            new Allowed("compliance", "\"Freelancer\"", false,
                    "Existence de la fiche avant le dépôt d'une pièce par l'Admin", README));

    // ---------- Règles ----------

    @Test
    void every_table_and_view_created_by_a_migration_has_an_owner() {
        Set<String> created = migrationObjects(MIGRATIONS);
        assertThat(created).as("tables et vues des migrations sans propriétaire dans OWNERS")
                .isSubsetOf(OWNERS.keySet());
        assertThat(OWNERS.keySet()).as("propriétaires de tables absentes des migrations").isSubsetOf(created);
    }

    @Test
    void modules_respect_table_ownership() {
        List<String> violations = violations(scan(SOURCES), viewsOf(MIGRATIONS), ALLOWLIST);
        assertThat(violations).as("règle R-02 (backend/README.md, 2.1 § 11)").isEmpty();
    }

    @Test
    void allowlist_is_justified_and_still_needed() {
        List<Use> uses = scan(SOURCES);
        for (Allowed a : ALLOWLIST) {
            assertThat(a.reason()).as(a.module() + " → " + a.table()).isNotBlank();
            assertThat(OWNERS.get(a.table())).as(a.table() + " : table connue d'un autre module").isNotNull().isNotEqualTo(a.module());
            Path doc = REPOSITORY.resolve(a.doc());
            assertThat(doc).as(a.doc()).exists();
            assertThat(read(doc)).as(a.doc() + " cite la règle").contains("R-02");
            List<Use> matching = uses.stream().filter(u -> u.module().equals(a.module()) && u.table().equals(a.table())).toList();
            assertThat(matching).as("entrée inutile : " + a.module() + " → " + a.table()).isNotEmpty();
            if (a.locks()) assertThat(matching).as("verrou inutile : " + a.module() + " → " + a.table())
                    .anyMatch(u -> u.access() == Access.LOCK);
        }
        assertThat(ALLOWLIST.stream().map(a -> a.module() + a.table()).distinct()).hasSameSizeAs(ALLOWLIST);
    }

    @Test
    void the_scanner_bites_on_a_bad_sample() {
        String sample = """
                package com.freelancehub.absence.internal;
                class Sample {
                    // UPDATE "Timesheet" SET status = 'DRAFT' : commentaire, ignoré
                    /* SELECT * FROM "User" : commentaire, ignoré */
                    void write() { jdbc.sql("UPDATE \\"Timesheet\\" SET status = 'DRAFT' WHERE id = :id").update(); }
                    void read() {
                        jdbc.sql(\"""
                                SELECT u.name, a.id FROM "Absence" a JOIN "User" u ON u.id = a."freelancerId"
                                \""").query();
                    }
                    void lock() { jdbc.sql("SELECT id FROM \\"Freelancer\\" WHERE id = :id FOR UPDATE").query(); }
                    void own() { jdbc.sql("DELETE FROM \\"Absence\\" WHERE id = :id").update(); }
                    void view() { jdbc.sql("UPDATE reporting_missions SET name = 'x'").update(); }
                    void dynamic() { jdbc.sql("DELETE FROM " + TABLE).update(); jdbc.sql("SELECT * FROM %s".formatted(t)); }
                    void audit() { return new AuditEntry(actorId, "Contract", id, "UPDATE"); }
                    String label() { return "Absence"; }
                    char quote() { return '"'; }
                    String update() { return "UPDATE " + table + " SET x = 1"; }
                }
                """;
        List<Use> uses = uses("absence", "Sample.java", sample);
        assertThat(uses).extracting(u -> u.table() + " " + u.access())
                .containsExactlyInAnyOrder("\"Timesheet\" WRITE", "\"Absence\" READ", "\"User\" READ", "\"Freelancer\" LOCK",
                        "\"Absence\" WRITE", "reporting_missions WRITE", DYNAMIC + " WRITE", DYNAMIC + " WRITE", DYNAMIC + " WRITE");
        List<String> violations = violations(uses, Set.of("reporting_missions"),
                List.of(new Allowed("absence", "\"Freelancer\"", false, "lecture seule", README)));
        assertThat(violations).hasSize(7)
                .anyMatch(v -> v.contains("écrit \"Timesheet\"") && v.contains("timesheet"))
                .anyMatch(v -> v.contains("lit \"User\"") && v.contains("liste blanche"))
                .anyMatch(v -> v.contains("verrouille \"Freelancer\""))
                .anyMatch(v -> v.contains("vue reporting_missions"))
                .anyMatch(v -> v.contains("Sample.java:14") && v.contains("dynamique"))
                .noneMatch(v -> v.contains("\"Absence\""));
        assertThat(violations.stream().filter(v -> v.contains("dynamique"))).hasSize(3)
                .anyMatch(v -> v.contains("Sample.java:18")).noneMatch(v -> v.contains("Sample.java:15"));
    }

    // ---------- Analyse ----------

    /** Table ou vue citée dans un littéral SQL d'un module, avec le type d'accès. */
    record Use(String module, String file, int line, String table, Access access) {}

    static List<String> violations(List<Use> uses, Set<String> views, List<Allowed> allowlist) {
        List<String> out = new ArrayList<>();
        for (Use u : uses) {
            String where = u.file() + ":" + u.line() + " (" + u.module() + ") ";
            if (u.table().equals(DYNAMIC)) {
                out.add(where + "nom de table construit hors du littéral (concaténation ou %s) : nom dynamique interdit");
                continue;
            }
            String owner = OWNERS.get(u.table());
            if (u.access() == Access.WRITE) {
                if (views.contains(u.table())) out.add(where + "écrit dans la vue " + u.table() + " : les vues sont en lecture seule");
                else if (!owner.equals(u.module())) out.add(where + "écrit " + u.table() + ", table du module " + owner);
                continue;
            }
            if (owner.equals(u.module())) continue;
            Allowed allowed = allowlist.stream().filter(a -> a.module().equals(u.module()) && a.table().equals(u.table()))
                    .findFirst().orElse(null);
            String verb = u.access() == Access.LOCK ? "verrouille " : "lit ";
            if (allowed == null) out.add(where + verb + u.table() + ", table du module " + owner + ", hors liste blanche");
            else if (u.access() == Access.LOCK && !allowed.locks())
                out.add(where + verb + u.table() + " : la liste blanche n'admet qu'une lecture");
        }
        return out;
    }

    static final String DYNAMIC = "<dynamique>";

    static List<Use> scan(Path root) {
        List<Use> uses = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
                Path relative = root.relativize(file);
                String module = relative.getNameCount() > 1 ? relative.getName(0).toString() : "application";
                uses.addAll(uses(module, relative.toString(), read(file)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return uses;
    }

    private static final Pattern WRITE_BEFORE = Pattern.compile("(?i)(?:\\bINSERT\\s+INTO|\\bUPDATE(?:\\s+ONLY)?|\\bDELETE\\s+FROM(?:\\s+ONLY)?"
            + "|\\bMERGE\\s+INTO|\\bTRUNCATE(?:\\s+TABLE)?(?:\\s+ONLY)?|\\bCOPY|\\bALTER\\s+(?:TABLE|VIEW)(?:\\s+IF\\s+EXISTS)?(?:\\s+ONLY)?"
            + "|\\bDROP\\s+(?:TABLE|VIEW|MATERIALIZED\\s+VIEW)(?:\\s+IF\\s+EXISTS)?|\\bCREATE\\s+(?:OR\\s+REPLACE\\s+)?(?:TABLE|VIEW|MATERIALIZED\\s+VIEW)"
            + "(?:\\s+IF\\s+NOT\\s+EXISTS)?|\\bREFRESH\\s+MATERIALIZED\\s+VIEW|\\bTRUNCATE\\b[^;]*,)\\s*$");
    private static final Pattern LOCK_BEFORE = Pattern.compile("(?i)\\bLOCK(?:\\s+TABLE)?(?:\\s+ONLY)?\\s*$|\\bLOCK\\b[^;]*,\\s*$");
    private static final Pattern ROW_LOCK = Pattern.compile("(?i)\\bFOR\\s+(?:NO\\s+KEY\\s+)?UPDATE\\b|\\bFOR\\s+(?:KEY\\s+)?SHARE\\b");
    /** Mot-clé suivi d'un nom de table qui n'est pas dans le littéral. */
    private static final Pattern DYNAMIC_TABLE = Pattern.compile(
            "(?i)(?:(?<!\\bFOR )(?<!\\bKEY )\\b(?:FROM|JOIN|INTO|UPDATE|TABLE|TRUNCATE|USING|ONLY)\\s*$)"
                    + "|\\b(?:FROM|JOIN|INTO|UPDATE|TABLE|TRUNCATE|USING)\\s+%s");

    /** Accès aux tables connues dans les littéraux d'une source Java. */
    static List<Use> uses(String module, String file, String source) {
        List<Use> out = new ArrayList<>();
        for (Literal lit : literals(source)) {
            String text = lit.text().replaceAll("\\s+", " ");
            // Un mot seul (action d'audit "UPDATE", libellé) n'est pas une requête ; "UPDATE " suivi d'une concaténation, si.
            boolean bareWord = lit.text().matches("[A-Za-z_]+");
            if (!bareWord && DYNAMIC_TABLE.matcher(text).find()) out.add(new Use(module, file, lit.line(), DYNAMIC, Access.WRITE));
            boolean rowLock = ROW_LOCK.matcher(text).find();
            for (String table : OWNERS.keySet()) {
                Matcher m = (table.startsWith("\"") ? Pattern.compile(Pattern.quote(table))
                        : Pattern.compile("(?i)(?<![\\w\"])" + Pattern.quote(table) + "(?![\\w\"])")).matcher(text);
                while (m.find()) {
                    String before = text.substring(0, m.start());
                    Access access = WRITE_BEFORE.matcher(before).find() ? Access.WRITE
                            : LOCK_BEFORE.matcher(before).find() || rowLock ? Access.LOCK : Access.READ;
                    out.add(new Use(module, file, lit.line(), table, access));
                }
            }
        }
        return out;
    }

    /** Littéral de chaîne ou bloc de texte (contenu, échappements usuels résolus) et sa ligne de début. */
    record Literal(int line, String text) {}

    /** Lexique Java réduit : commentaires sautés, caractères et chaînes distingués, blocs de texte reconnus. */
    static List<Literal> literals(String src) {
        List<Literal> out = new ArrayList<>();
        int i = 0, line = 1, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '\n') { line++; i++; continue; }
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') i++;
                continue;
            }
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                int end = src.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                line += count(src, i, end, '\n');
                i = end;
                continue;
            }
            if (c == '\'') {
                i++;
                while (i < n && src.charAt(i) != '\'') i += src.charAt(i) == '\\' ? 2 : 1;
                i++;
                continue;
            }
            if (src.startsWith("\"\"\"", i)) {
                int start = line, j = i + 3;
                StringBuilder text = new StringBuilder();
                while (j < n && !src.startsWith("\"\"\"", j)) {
                    char d = src.charAt(j);
                    if (d == '\\' && j + 1 < n) {
                        if (src.charAt(j + 1) == '\n') line++;
                        text.append(unescape(src.charAt(j + 1)));
                        j += 2;
                        continue;
                    }
                    if (d == '\n') line++;
                    text.append(d);
                    j++;
                }
                out.add(new Literal(start, text.toString()));
                i = j + 3;
                continue;
            }
            if (c == '"') {
                int j = i + 1;
                StringBuilder text = new StringBuilder();
                while (j < n && src.charAt(j) != '"' && src.charAt(j) != '\n') {
                    char d = src.charAt(j);
                    if (d == '\\' && j + 1 < n) { text.append(unescape(src.charAt(j + 1))); j += 2; continue; }
                    text.append(d);
                    j++;
                }
                out.add(new Literal(line, text.toString()));
                i = j + 1;
                continue;
            }
            i++;
        }
        return out;
    }

    private static String unescape(char c) {
        return switch (c) {
            case 'n', 'r', 't', 's', '\n' -> " ";
            default -> String.valueOf(c);
        };
    }

    private static int count(String s, int from, int to, char c) {
        int k = 0;
        for (int i = from; i < to; i++) if (s.charAt(i) == c) k++;
        return k;
    }

    // ---------- Migrations ----------

    private static final Pattern CREATE = Pattern.compile("(?i)\\bCREATE\\s+(?:OR\\s+REPLACE\\s+)?(TABLE|VIEW|MATERIALIZED\\s+VIEW)\\s+"
            + "(?:IF\\s+NOT\\s+EXISTS\\s+)?(\"[^\"]+\"|[A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern DROP = Pattern.compile("(?i)\\bDROP\\s+(?:TABLE|VIEW|MATERIALIZED\\s+VIEW)\\s+(?:IF\\s+EXISTS\\s+)?"
            + "(\"[^\"]+\"|[A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern RENAME = Pattern.compile("(?i)\\bALTER\\s+(?:TABLE|VIEW)\\b[^;]*\\bRENAME\\s+TO\\b");

    /** Tables et vues existantes après toutes les migrations (dans l'ordre des versions). */
    static Set<String> migrationObjects(Path dir) {
        return objects(dir, false);
    }

    static Set<String> viewsOf(Path dir) {
        return objects(dir, true);
    }

    private static Set<String> objects(Path dir, boolean viewsOnly) {
        Map<Integer, Path> byVersion = new TreeMap<>();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(f -> f.getFileName().toString().matches("V\\d+__.*\\.sql"))
                    .forEach(f -> byVersion.put(Integer.parseInt(f.getFileName().toString().replaceAll("^V(\\d+)__.*", "$1")), f));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Set<String> objects = new LinkedHashSet<>();
        for (Path file : byVersion.values()) {
            String sql = read(file).replaceAll("--[^\n]*", "");
            assertThat(RENAME.matcher(sql).find()).as(file + " renomme une table : mettre à jour OWNERS").isFalse();
            Matcher create = CREATE.matcher(sql);
            while (create.find()) {
                boolean view = create.group(1).toUpperCase(Locale.ROOT).contains("VIEW");
                if (!viewsOnly || view) objects.add(name(create.group(2)));
            }
            Matcher drop = DROP.matcher(sql);
            while (drop.find()) objects.remove(name(drop.group(1)));
        }
        return new TreeSet<>(objects);
    }

    private static String name(String identifier) {
        return identifier.startsWith("\"") ? identifier : identifier.toLowerCase(Locale.ROOT);
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
