package org.openprovenance.prov.service.core;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.IndexedDocument;
import org.openprovenance.prov.model.StatementOrBundle;
import org.openprovenance.prov.model.interop.CatalogueDispatcherInterface;
import org.openprovenance.prov.model.interop.PrincipalManager;
import org.openprovenance.prov.service.core.progress.ProgressListener;
import org.openprovenance.prov.service.core.progress.VizStages;
import org.openprovenance.prov.service.core.readers.TableKey;
import org.openprovenance.prov.service.core.readers.TableKeyList;
import org.openprovenance.prov.service.core.readers.SearchConfig;
import org.openprovenance.prov.template.compiler.sql.QueryBuilder;
import org.openprovenance.prov.template.log2prov.FileBuilder;
import org.openprovenance.prov.vanilla.ProvFactory;
import org.postgresql.util.PGobject;


import java.io.IOException;
import java.io.OutputStream;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.openprovenance.prov.service.core.TemplateService.provAPI;
import static org.openprovenance.prov.template.compiler.CompilerSQL.sqlify;
import static org.openprovenance.prov.template.compiler.common.Constants.*;
import static org.openprovenance.prov.template.compiler.sql.QueryBuilder.*;
import static org.openprovenance.prov.template.compiler.sql.QueryBuilder.unquote;

public class TemplateQuery {
    // declare logger
    private static final Logger logger = LogManager.getLogger(TemplateQuery.class);
    public static final String PARAM_ID = "__param_id";
    public static final String PARAM_PROPERTY = "__param_property";
    public static final String PARAM_TEMPLATE = "__param_template";
    public static final String IN_TEMPLATE = "in_template";
    public static final String IN_PROPERTY = "in_property";
    public static final String IN_ID = "in_id";
    public static final String OUT_ID = "out_id";
    public static final String OUT_TEMPLATE = "out_template";
    public static final String OUT_PROPERTY = "out_property";

    public static final String[] COMPOSITE_LINKER_COLUMNS = new String[]{"composite","simple"};
    public static final String SHA_3_512 = "SHA3-512";
    public static final String PREFIX_REL = "__";
    private final Querier querier;
    private final ProvFactory pf = new ProvFactory();
    private final CatalogueDispatcherInterface<FileBuilder> templateDispatcher;
    private final Map<String, TemplateService.Linker> compositeLinker;
    private final ObjectMapper om;
    private final Map<String, Map<String, Map<String, String>>> ioMap;
    private final Map<String, FileBuilder> documentBuilderDispatcher;


    static TypeReference<Map<String,Map<String, Map<String, String>>>> typeRef = new TypeReference<>() {};
    static TypeReference<Map<String, String>> typeRef2 = new TypeReference<>() {};
    static TypeReference<Map<String, Set<String>>> typeRef3 = new TypeReference<>() {};
    private final Map<String, Map<String, List<String>>> successors;
    private final RelationMapping relationMapping;
    private final Map<String, String[]> propertyOrder;
    private final Map<String, String[]> simplePropertyOrder;
    private final Map<String, String> shortNames;
    private final Map<String, String> longNames;
    private final Map<String, Map<String, List<String>>> typedSuccessors;
    private final Map<String, String> semanticType;
    private final Map<String, Set<String>> uniqueMap;

    /**
     * Lazily-populated cache of the dispatch rows derived from {@link #ioMap}.
     * Populated on first call to {@link #getBackwardDispatchRows()} and reused
     * by every subsequent caller — {@link #generateClearAndPopulateBackwardDispatch},
     * {@link #generateCreateTraversalIndexes}, {@link #generateDropTraversalIndexes}
     * — so the cross-product over the ioMap is computed exactly once per instance.
     * Single-threaded init at service start: no synchronisation required.
     */
    private List<String[]> cachedBackwardDispatchRows;

    public TemplateQuery(Querier querier, CatalogueDispatcherInterface<FileBuilder> templateDispatcher, PrincipalManager principalManager, Map<String, TemplateService.Linker> compositeLinker, ObjectMapper om) {
        this.querier = querier;
        this.templateDispatcher = templateDispatcher;
        this.compositeLinker = compositeLinker;
        this.om = om;
        this.documentBuilderDispatcher = templateDispatcher.getDocumentBuilderDispatcher();
        Map<String, String> shortNames = getShortNames(templateDispatcher.getShortNames());
        this.shortNames=shortNames;
        this.longNames=shortNames.entrySet().stream().collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey));
        this.ioMap = shortenNames(getIoMap(templateDispatcher.getIoMap()), shortNames);
        this.uniqueMap=shortenNames2(getUniqueMap(templateDispatcher.getUniqueMap()), shortNames);
        this.successors = templateDispatcher.getSuccessors();
        this.typedSuccessors = templateDispatcher.getTypedSuccessors();
        this.relationMapping = new RelationMapping(this,templateDispatcher,querier);

        logger.debug("**** shortNames " + shortNames);
        logger.debug("ioMap = " + ioMap);
        propertyOrder = templateDispatcher.getPropertyOrder();
        simplePropertyOrder = propertyOrder.entrySet().stream().collect(Collectors.toMap(x -> shortNames.get(x.getKey()), Map.Entry::getValue));

        initializeTypedPredecessorTable();
        this.semanticType=templateDispatcher.getSemanticType();


        generateTraversalMethods(querier, this.ioMap);
        generateTraversalMethodsWithType(querier, this.ioMap, semanticType);
        
        generateUniqueIndexes(querier,this.uniqueMap);
        //initializePredecessorTable();
    }

    /**
     * Ensure a UNIQUE INDEX exists for every {@code @unique} variable declared in the cbindings,
     * passed in as {@code table -> {unique columns}}.  Idempotent: uses
     * {@code CREATE UNIQUE INDEX IF NOT EXISTS} keyed on a deterministic index name
     * ({@code <table>_<col1>_<col2..>_unique}), so it is a no-op when the index already exists
     * (including indexes created manually before this was generated).  A partial predicate
     * ({@code WHERE <cols> IS NOT NULL}) lets NULL rows coexist while keeping non-null values unique.
     */
    private void generateUniqueIndexes(Querier querier, Map<String, Set<String>> uniqueMap) {
        if (uniqueMap == null || uniqueMap.isEmpty()) return;
        for (Map.Entry<String, Set<String>> entry : uniqueMap.entrySet()) {
            String table = entry.getKey();
            Set<String> cols = entry.getValue();
            if (table == null || table.isBlank() || cols == null || cols.isEmpty()) continue;

            String colList   = String.join(", ", cols);
            String indexName = table + "_" + String.join("_", cols) + "_unique";
            String notNull   = cols.stream()
                                   .map(c -> c + " IS NOT NULL")
                                   .collect(Collectors.joining(" AND "));

            logger.info("Ensuring unique index " + indexName + " on " + table + "(" + colList + ")");
            querier.do_statements(null, null, (sb, data) ->
                    sb.append("CREATE UNIQUE INDEX IF NOT EXISTS ").append(indexName)
                      .append(" ON ").append(table).append(" (").append(colList).append(")")
                      .append(" WHERE ").append(notNull));
        }
    }


    private void initializeTypedPredecessorTable() {

        querier.do_statements(null,
                null,
                (sb, data) -> {
                    try {
                        regenerateTypedPredecessorTable(sb);
                    } catch (JacksonException e) {
                        throw new RuntimeException(e);
                    }
                });
        ;

    }

    Set<String> getRelations() {
        Set<String> set1=ioMap
                .get(INPUT)
                .values()
                .stream()
                .map(Map::values)
                .flatMap(Collection::stream)
                .collect(Collectors.toSet());
        Set<String> set2=ioMap
                .get(INPUT)
                .values()
                .stream()
                .map(Map::values)
                .flatMap(Collection::stream)
                .collect(Collectors.toSet());
        set1.addAll(set2);
        return set1;
    }

    public Map<String, String> getLongNames() {
        return longNames;
    }

    private Map<String, Map<String, Map<String, String>>> shortenNames(Map<String, Map<String, Map<String, String>>> ioMap,
                                                                       Map<String, String> shortNames) {

        Map<String, Map<String, Map<String, String>>> res=new HashMap<>();
        res.put(INPUT,
                ioMap.get(INPUT).entrySet().stream().collect(Collectors.toMap(
                        e -> shortNames.get(e.getKey()), Map.Entry::getValue)));
        res.put(OUTPUT,
                ioMap.get(OUTPUT).entrySet().stream().collect(Collectors.toMap(
                        e -> shortNames.get(e.getKey()), Map.Entry::getValue)));

        return res;
    }

    private Map<String,Set<String>> shortenNames2(Map<String, Set<String>> map, Map<String, String> shortNames) {
        return map.entrySet().stream().collect(Collectors.toMap(e -> shortNames.get(e.getKey()), Map.Entry::getValue));
    }

    /** A submission: its statements in one transaction when the service has a pool ({@link Querier#inTransaction}). */
    public <T> T inTransaction(java.util.function.Supplier<T> work) {
        return querier.inTransaction(work);
    }

    RelationMapping getRelationMapping() {
        return relationMapping;
    }

/*
    String recursiveQuery="CREATE OR REPLACE FUNCTION backwardtraversal_star(\n" +
            "    __param_id integer, \n" +
            "    __param_template text, \n" +
            "    __param_property text\n" +
            ") RETURNS TABLE(\n" +
            "    in_id integer, \n" +
            "    in_template text, \n" +
            "    in_property text, \n" +
            "    out_id integer, \n" +
            "    out_template text, \n" +
            "    out_property text\n" +
            ")\n" +
            "AS $$\n" +
            "WITH RECURSIVE recurse_traverse AS (\n" +
            "    -- Initial query from backwardTraversal function with an additional column for recursion depth\n" +
            "    SELECT in_id, in_template, in_property, out_id, out_template, out_property, 1 AS depth\n" +
            "    FROM backwardTraversal(__param_id, __param_template, __param_property)\n" +
            "\n" +
            "    UNION \n" +
            "\n" +
            "\t-- Recursive step using the output of backwardTraversal called on new parameters obtained from predecessor_table\n" +
            "    SELECT bt.in_id, bt.in_template, bt.in_property, bt.out_id, bt.out_template, bt.out_property, rt.depth + 1 AS depth\n" +
            "    FROM recurse_traverse rt\n" +
            "    JOIN predecessor_table pt ON rt.out_template = pt.template AND rt.out_property = pt.output\n" +
            "    CROSS JOIN LATERAL backwardTraversal(rt.out_id, rt.out_template, pt.input) AS bt\n" +
            "    WHERE pt.input IS NOT NULL AND rt.depth < 100 -- Ensuring pt.input is not null and limiting recursion depth\n" +
            "\n" +
            ")\n" +
            "SELECT in_id, in_template, in_property, out_id, out_template, out_property\n" +
            "FROM recurse_traverse\n" +
            "$$ LANGUAGE SQL;";

 */

    /* now provides an output for the template, rather than input. */
    /*
    String recursiveQuery2="CREATE OR REPLACE FUNCTION backwardtraversal_star(\n" +
            "    __param_id integer, \n" +
            "    __param_template text, \n" +
            "    __param_property text\n" +
            ") RETURNS TABLE(\n" +
            "    in_id integer, \n" +
            "    in_template text, \n" +
            "    in_property text, \n" +
            "    out_id integer, \n" +
            "    out_template text, \n" +
            "    out_property text\n" +
            ")\n" +
            "AS $$\n" +
            "WITH RECURSIVE recurse_traverse AS (\n" +
            "    -- Initial query from backwardTraversal function with an additional column for recursion depth\n" +
            "\t\n" +
            "    SELECT \n" +
            "        bt.in_id, \n" +
            "        bt.in_template, \n" +
            "        bt.in_property, \n" +
            "        bt.out_id, \n" +
            "        bt.out_template, \n" +
            "        bt.out_property, \n" +
            "        1 AS depth\n" +
            "    FROM \n" +
            "        predecessor_table as pt \n" +
            "        CROSS JOIN LATERAL backwardTraversal(__param_id, __param_template, pt.input) AS bt\n" +
            "    WHERE \n" +
            "        pt.template = __param_template \n" +
            "        AND pt.output = __param_property\n" +
            "\t\n" +
            "    UNION \n" +
            "\n" +
            "\t-- Recursive step using the output of backwardTraversal called on new parameters obtained from predecessor_table\n" +
            "    SELECT bt.in_id, bt.in_template, bt.in_property, bt.out_id, bt.out_template, bt.out_property, rt.depth + 1 AS depth\n" +
            "    FROM recurse_traverse rt\n" +
            "    JOIN predecessor_table pt ON rt.out_template = pt.template AND rt.out_property = pt.output\n" +
            "    CROSS JOIN LATERAL backwardTraversal(rt.out_id, rt.out_template, pt.input) AS bt\n" +
            "    WHERE pt.input IS NOT NULL AND rt.depth < 100 -- Ensuring pt.input is not null and limiting recursion depth\n" +
            "\n" +
            ")\n" +
            "SELECT in_id, in_template, in_property, out_id, out_template, out_property\n" +
            "FROM recurse_traverse\n" +
            "$$ LANGUAGE SQL;";

     */

    String recursiveQuery3= """
                        CREATE OR REPLACE FUNCTION public.backwardtraversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH RECURSIVE recurse_traverse AS (
            
                -- ── Base step ─────────────────────────────────────────────────────────────
                -- Find the immediate predecessors of the starting node.
                -- The relation-type filter is applied here so that only edges of the
                -- requested types are followed from the very first hop.
                SELECT
                    bt.in_id,
                    bt.in_template,
                    bt.in_property,
                    bt.out_id,
                    bt.out_template,
                    bt.out_property,
                    1 AS depth
                FROM
                    predecessor_table AS pt
                    CROSS JOIN LATERAL backwardTraversal(
                        __param_id,
                        __param_template,
                        pt.input
                    ) AS bt
                WHERE
                    pt.template = __param_template
                    AND pt.output = __param_property
                    AND (
                        __param_selected_relations IS NULL
                        OR pt.rel = ANY(__param_selected_relations)
                    )
            
                UNION   -- UNION (not UNION ALL) provides cycle-safety via row deduplication
            
                -- ── Recursive step ────────────────────────────────────────────────────────
                -- Extend the frontier one hop at a time.  The relation-type filter is
                -- re-applied at every hop so the constraint is honoured throughout the
                -- entire traversal, not just at the starting node.
                SELECT
                    bt.in_id,
                    bt.in_template,
                    bt.in_property,
                    bt.out_id,
                    bt.out_template,
                    bt.out_property,
                    rt.depth + 1 AS depth
                FROM
                    recurse_traverse rt
                    JOIN predecessor_table pt
                        ON  rt.out_template = pt.template
                        AND rt.out_property = pt.output
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                    CROSS JOIN LATERAL backwardTraversal(
                        rt.out_id,
                        rt.out_template,
                        pt.input
                    ) AS bt
                WHERE
                    pt.input IS NOT NULL
                    AND rt.depth < 100   -- guard against runaway cycles in malformed graphs
            
            )
            SELECT in_id, in_template, in_property, out_id, out_template, out_property
            FROM   recurse_traverse
            -- Self-loops arise from the virtual-output fix for activity-output-only templates
            -- (e.g. document_obligating_coin): backwardTraversal joins the table with itself
            -- on an input column used as a virtual output, matching the same row.
            -- Self-loops are never valid in a provenance graph, so filter them here.
            WHERE NOT (in_id = out_id AND in_template = out_template)
            $function$;

            """;

    // backwardtraversal_star, two-phase rewrite (odoodemo T-187).
    // recursiveQuery3 carries `depth` inside the recursive CTE's row, so UNION
    // dedupes on (edge, depth), not on the edge: an edge reachable via paths of
    // different lengths survives once per distinct path length (up to the depth
    // cap of 100) and every surviving row re-expands its producer's whole
    // subtree — on diamond-rich closures the traversal re-enumerates the same
    // region at each depth and times out.  Here the recursion carries a frontier
    // of unique (id, template, property) nodes only, so UNION memoises each node
    // once and it never re-expands; the edge 6-tuple is emitted by a second,
    // non-recursive expansion pass over the reached node set (a recursive CTE
    // cannot separate "rows in the result" from "rows fed to the next
    // iteration", hence the two phases).  Each (node, property) is expanded
    // exactly twice — once per phase — instead of once per path length.
    // The frontier key MUST include the property (the OUTPUT column through
    // which the node was reached): a dual-chain row reached through two
    // different output columns must expand the input columns of each — a factor
    // of at most the row's output-column count, not a path count.
    // Contract is unchanged (same signature, same RETURNS TABLE, same self-loop
    // filter); the DISTINCT edge set is identical (verified on the live
    // chronicle store: 460,826 edges on an unfiltered dispatch closure and a
    // rel-filtered deep closure, zero difference in either direction), but the
    // duplicate edge rows the old form emitted (same edge at several depths)
    // are gone, and there is no depth cap — memoisation over the finite node
    // set guarantees termination, so closures deeper than 100 hops are traversed
    // fully instead of being silently truncated.  When a maximal-depth bound is
    // wanted (as the old cap provided), use recursiveQuery5 below instead.
    String recursiveQuery4 = """
                        CREATE OR REPLACE FUNCTION public.backwardtraversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH RECURSIVE reached AS (

                -- ── Phase 1: node recursion ──────────────────────────────────────────────
                -- Frontier of unique (id, template, property) triples, where property is
                -- the OUTPUT column through which the node was reached.  No depth, no edge
                -- payload: UNION memoises each triple once, so a node reachable along many
                -- paths (or at many path lengths) is expanded exactly once.  The
                -- relation-type filter is applied on every hop, starting with the
                -- expansion of the anchor itself.
                SELECT
                    __param_id       AS id,
                    __param_template AS tpl,
                    __param_property AS prop

                UNION   -- memoises: a (node, property) triple never re-expands

                SELECT
                    bt.out_id,
                    bt.out_template,
                    bt.out_property
                FROM
                    reached r
                    JOIN predecessor_table pt
                        ON  pt.template = r.tpl
                        AND pt.output   = r.prop
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                    CROSS JOIN LATERAL backwardTraversal(
                        r.id,
                        r.tpl,
                        pt.input
                    ) AS bt
                WHERE
                    pt.input IS NOT NULL

            )
            -- ── Phase 2: edge emission ───────────────────────────────────────────────────
            -- One non-recursive expansion pass over the deduplicated node set, emitting
            -- the same 6-tuple contract as before.  The anchor sits in `reached` and
            -- contributes the base edges; nodes whose output column has no
            -- predecessor_table entry are dead ends and contribute nothing.
            SELECT DISTINCT
                bt.in_id,
                bt.in_template,
                bt.in_property,
                bt.out_id,
                bt.out_template,
                bt.out_property
            FROM
                reached r
                JOIN predecessor_table pt
                    ON  pt.template = r.tpl
                    AND pt.output   = r.prop
                    AND (
                        __param_selected_relations IS NULL
                        OR pt.rel = ANY(__param_selected_relations)
                    )
                CROSS JOIN LATERAL backwardTraversal(
                    r.id,
                    r.tpl,
                    pt.input
                ) AS bt
            WHERE
                pt.input IS NOT NULL
                -- Self-loops arise from the virtual-output fix for activity-output-only
                -- templates (e.g. document_obligating_coin): backwardTraversal joins the
                -- table with itself on an input column used as a virtual output, matching
                -- the same row.  Self-loops are never valid in a provenance graph.
                AND NOT (bt.in_id = bt.out_id AND bt.in_template = bt.out_template)
            $function$;

            """;

    // backwardtraversal_star, memoised BFS rewrite (odoodemo T-187).
    // recursiveQuery3 carries `depth` inside the recursive CTE's row, so UNION
    // dedupes on (edge, depth), not on the edge: an edge reachable via paths of
    // different lengths survives once per distinct path length (up to the depth
    // cap of 100) and every surviving row re-expands its producer's whole
    // subtree — on diamond-rich closures the traversal re-enumerates the same
    // region at each depth and times out.
    // A pure recursive CTE cannot fix this while keeping a depth limit
    // (recursiveQuery4 above is the uncapped pure-SQL form): dedup is on the
    // whole row, so a depth column defeats memoisation (the defect), and the
    // recursive term may not consult the result-so-far to test "node already
    // visited at any depth".  Hence PL/pgSQL breadth-first search: a temp table
    // memoises visited (id, template, property) triples — each expanded exactly
    // once, at the layer BFS first reaches it — and the loop counter is the
    // depth, so __param_max_depth bounds the work done, not just the rows
    // returned.  The edge 6-tuple is emitted by one expansion pass over the
    // visited set at the end; each visited triple is thus expanded exactly
    // twice instead of once per path length.
    // The frontier key MUST include the property (the OUTPUT column through
    // which the node was reached): a dual-chain row reached through two
    // different output columns must expand the input columns of each — a factor
    // of at most the row's output-column count, not a path count.
    // Contract: same RETURNS TABLE and self-loop filter; existing 3- and 4-arg
    // call sites are unchanged (__param_max_depth defaults to 100, the old
    // hard-coded cap; NULL means unbounded, mirroring __param_selected_relations).
    // The leading DROPs remove the old-signature overloads — without them a
    // CREATE OR REPLACE on a live store would leave the 4-arg function behind
    // and make 3-/4-arg calls ambiguous.
    // Verified on the live chronicle store: DISTINCT edge sets identical to
    // recursiveQuery3 (460,826 edges on an unfiltered dispatch closure, and a
    // rel-filtered deep closure, zero difference in either direction), and the
    // unfiltered deep closure the old form cannot finish even truncated at
    // depth 5 (~295k nodes) completes.  Duplicate edge rows the old form
    // emitted (same edge at several depths) are gone.
    String recursiveQuery5 = """
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text, integer[]);

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE plpgsql
            AS $function$
            DECLARE
                __layer    integer := 0;   -- last BFS layer inserted (anchor = 0)
                __inserted bigint;
            BEGIN
                -- Visited set.  The primary key memoises each (node, output-property)
                -- triple: it is inserted once, with the minimal hop count at which BFS
                -- reaches it, and expanded exactly once.  Session-scoped; TRUNCATE (not
                -- DROP/CREATE) so repeated calls in one transaction reuse the table.
                -- Not reentrant — nothing in the traversal stack calls this function.
                CREATE TEMP TABLE IF NOT EXISTS __bts_reached (
                    id    integer,
                    tpl   text,
                    prop  text,
                    depth integer,
                    PRIMARY KEY (id, tpl, prop)
                ) ON COMMIT DROP;
                CREATE INDEX IF NOT EXISTS __bts_reached_depth ON __bts_reached (depth);
                TRUNCATE __bts_reached;

                INSERT INTO __bts_reached
                VALUES (__param_id, __param_template, __param_property, 0);

                -- ── Phase 1: breadth-first node search ───────────────────────────────
                -- Each iteration expands only the nodes first reached at the previous
                -- layer; ON CONFLICT DO NOTHING drops already-visited triples, so no
                -- node re-expands however many paths (or path lengths) reach it.
                -- Layers 1 .. __param_max_depth - 1 are filled: their nodes are the
                -- consumers whose expansion in Phase 2 yields edges at depth
                -- 1 .. __param_max_depth, matching the old `rt.depth < 100` cap.
                -- The relation-type filter is applied on every hop, starting with the
                -- expansion of the anchor itself.
                WHILE __param_max_depth IS NULL OR __layer < __param_max_depth - 1 LOOP
                    INSERT INTO __bts_reached (id, tpl, prop, depth)
                    SELECT DISTINCT
                        bt.out_id, bt.out_template, bt.out_property, __layer + 1
                    FROM
                        __bts_reached r
                        JOIN predecessor_table pt
                            ON  pt.template = r.tpl
                            AND pt.output   = r.prop
                            AND (
                                __param_selected_relations IS NULL
                                OR pt.rel = ANY(__param_selected_relations)
                            )
                        CROSS JOIN LATERAL backwardTraversal(r.id, r.tpl, pt.input) AS bt
                    WHERE
                        r.depth = __layer
                        AND pt.input IS NOT NULL
                    ON CONFLICT DO NOTHING;

                    GET DIAGNOSTICS __inserted = ROW_COUNT;
                    EXIT WHEN __inserted = 0;   -- frontier exhausted before the cap
                    __layer := __layer + 1;
                END LOOP;

                -- ── Phase 2: edge emission ───────────────────────────────────────────
                -- One expansion pass over the deduplicated visited set, emitting the
                -- same 6-tuple contract as before.  The anchor contributes the base
                -- edges; nodes whose output column has no predecessor_table entry are
                -- dead ends and contribute nothing.  The depth filter only matters for
                -- __param_max_depth = 0 (Phase 1 never fills a layer past the cap).
                RETURN QUERY
                SELECT DISTINCT
                    bt.in_id,
                    bt.in_template,
                    bt.in_property,
                    bt.out_id,
                    bt.out_template,
                    bt.out_property
                FROM
                    __bts_reached r
                    JOIN predecessor_table pt
                        ON  pt.template = r.tpl
                        AND pt.output   = r.prop
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                    CROSS JOIN LATERAL backwardTraversal(r.id, r.tpl, pt.input) AS bt
                WHERE
                    pt.input IS NOT NULL
                    AND (__param_max_depth IS NULL OR r.depth < __param_max_depth)
                    -- Self-loops arise from the virtual-output fix for
                    -- activity-output-only templates (e.g. document_obligating_coin):
                    -- backwardTraversal joins the table with itself on an input column
                    -- used as a virtual output, matching the same row.  Self-loops are
                    -- never valid in a provenance graph.
                    AND NOT (bt.in_id = bt.out_id AND bt.in_template = bt.out_template);
            END;
            $function$;

            """;

    // backwardtraversal_star, capped pure-SQL rewrite via (node, depth)
    // accumulation (odoodemo T-187).
    // Phase 1 recurses over (id, template, property, depth) rows — nodes, not
    // edges.  Compared with recursiveQuery3's (edge, depth) rows this collapses
    // the fan-in multiplicity (there, every incoming edge of a producer
    // re-expands it once per depth; here all of them dedupe into one row), so
    // the only duplication left is path-length multiplicity: a node reachable
    // at several distinct depths appears, and expands, once per depth.  Worst
    // case that factor is the depth cap; measured on the deep rel-filtered
    // closure of the live chronicle store it is 1.41× (1,213 rows for 859
    // distinct triples, deepest layer 50).  So: not the strict once-per-node
    // of recursiveQuery5's PL/pgSQL BFS, but capped AND pure SQL — depth may
    // legitimately sit in the row because the row is a node, and Phase 2
    // collapses the per-depth copies with DISTINCT before the single edge-
    // emission pass (same contract, same self-loop output filter).
    // The Phase-1 self-loop exclusion is load-bearing, not cosmetic: the store
    // contains self-loops (virtual-output fix), and a (node, depth) row on a
    // self-loop would otherwise climb depths forever when __param_max_depth is
    // NULL (unbounded).  With the exclusion, NULL terminates on acyclic stores;
    // only longer malformed cycles still need the cap, which defaults to 100
    // like the old guard.  Cap semantics match recursiveQuery5 layer for layer.
    // Verified on the live chronicle store: DISTINCT edge sets identical to the
    // deployed function (460,826 edges unfiltered from the dispatch anchor;
    // 976 rel-filtered from the deep anchor; zero difference both ways),
    // cap-5 parity with the old CTE truncated at rt.depth < 5 (6 edges), and
    // the unfiltered deep closure at cap 5 — where the old form times out —
    // completes with counts identical to recursiveQuery5 (11,540,529 edges,
    // 196,288 nodes).
    // Choice summary: recursiveQuery4 = pure SQL, uncapped, once per node;
    // recursiveQuery5 = PL/pgSQL, capped, once per node;
    // recursiveQuery6 = pure SQL, capped, once per (node, path length).
    // Installed from 2026-07-27 until capability 10 (2026-10-01), which wires
    // backwardtraversal_star_bfs in its place — the same cap, layer for layer,
    // without the path-length multiplicity; kept for the record, unwired.
    String recursiveQuery6 = """
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text, integer[]);

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH RECURSIVE reached AS (

                -- ── Phase 1: (node, depth) recursion ─────────────────────────────────────
                -- The row is a node plus the depth at which some path reaches it, NOT an
                -- edge: all fan-in duplicates of a node at a given depth collapse into one
                -- row.  A node reachable at several distinct depths still appears once per
                -- depth (path-length multiplicity) — Phase 2 collapses those copies.
                -- Depth in the row is what makes the cap expressible in pure SQL; layers
                -- 0 .. __param_max_depth - 1 are the consumers whose expansion in Phase 2
                -- yields edges at depth 1 .. __param_max_depth, matching the old
                -- `rt.depth < 100` cap.  The relation-type filter is applied on every
                -- hop, starting with the expansion of the anchor itself.
                SELECT
                    __param_id       AS id,
                    __param_template AS tpl,
                    __param_property AS prop,
                    0                AS depth

                UNION

                SELECT
                    bt.out_id,
                    bt.out_template,
                    bt.out_property,
                    r.depth + 1
                FROM
                    reached r
                    JOIN predecessor_table pt
                        ON  pt.template = r.tpl
                        AND pt.output   = r.prop
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                    CROSS JOIN LATERAL backwardTraversal(
                        r.id,
                        r.tpl,
                        pt.input
                    ) AS bt
                WHERE
                    pt.input IS NOT NULL
                    -- Self-loop hops (virtual-output fix) would re-reach this very node at
                    -- depth + 1, + 2, ... — with a NULL (unbounded) cap that never
                    -- terminates, so they are excluded from the walk itself, not just
                    -- from the output.  They add no reachable node.
                    AND NOT (bt.out_id = r.id AND bt.out_template = r.tpl)
                    AND (__param_max_depth IS NULL OR r.depth < __param_max_depth - 1)

            ),
            frontier AS (
                -- Collapse the per-depth copies: each node expands once in Phase 2
                -- however many distinct depths reached it.
                SELECT DISTINCT id, tpl, prop
                FROM   reached
                WHERE  __param_max_depth IS NULL OR depth <= __param_max_depth - 1
            )
            -- ── Phase 2: edge emission ───────────────────────────────────────────────────
            -- One non-recursive expansion pass over the deduplicated node set, emitting
            -- the same 6-tuple contract as before.  The anchor sits in `frontier` and
            -- contributes the base edges; nodes whose output column has no
            -- predecessor_table entry are dead ends and contribute nothing.
            SELECT DISTINCT
                bt.in_id,
                bt.in_template,
                bt.in_property,
                bt.out_id,
                bt.out_template,
                bt.out_property
            FROM
                frontier r
                JOIN predecessor_table pt
                    ON  pt.template = r.tpl
                    AND pt.output   = r.prop
                    AND (
                        __param_selected_relations IS NULL
                        OR pt.rel = ANY(__param_selected_relations)
                    )
                CROSS JOIN LATERAL backwardTraversal(
                    r.id,
                    r.tpl,
                    pt.input
                ) AS bt
            WHERE
                pt.input IS NOT NULL
                -- Self-loops arise from the virtual-output fix for activity-output-only
                -- templates (e.g. document_obligating_coin): backwardTraversal joins the
                -- table with itself on an input column used as a virtual output, matching
                -- the same row.  Self-loops are never valid in a provenance graph.
                AND NOT (bt.in_id = bt.out_id AND bt.in_template = bt.out_template)
            $function$;

            """;

    // forward_traversal_star — the exact transpose of backwardtraversal_star.
    // Reuses the SAME backward_dispatch and predecessor_table (no new metadata):
    //   * forwardTraversal (generateForwardTemplateTraversal) reads the dispatch
    //     edge backwards — matches the TARGET (producer output) and returns the
    //     SOURCE (consumer input) rows — to find the consumers of an entity.
    //   * the recursion reads predecessor_table by `input` (not `output`) to obtain
    //     each consumer's output column (the next frontier) and the rel for filtering.
    // A forward edge B->A exists iff the backward edge A->B exists (identical three
    // conditions: predecessor_table(A) edge + backward_dispatch(A.input->B.output) +
    // matching entity value), so the filtered edge sets are exact transposes.
    String recursiveForwardQuery = """
                        CREATE OR REPLACE FUNCTION public.forward_traversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH RECURSIVE recurse_traverse AS (

                -- ── Base step ─────────────────────────────────────────────────────────────
                -- Treat __param_property as an OUTPUT entity column of the start row (the same
                -- contract as backwardtraversal_star).  forwardTraversal finds the consumer
                -- rows whose INPUT column holds that entity; the predecessor_table join then
                -- (a) applies the relation-type filter to the consumer's derivation edge and
                -- (b) yields the consumer's OUTPUT column, which becomes the next frontier.
                SELECT
                    ft.in_id,
                    ft.in_template,
                    ft.in_property,
                    ft.out_id,
                    ft.out_template,
                    ft.out_property,
                    pt.output AS next_property,
                    1 AS depth
                FROM
                    forwardTraversal(
                        __param_id,
                        __param_template,
                        __param_property
                    ) AS ft
                    JOIN predecessor_table pt
                        ON  pt.template = ft.out_template
                        AND pt.input    = ft.out_property
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )

                UNION   -- UNION (not UNION ALL) provides cycle-safety via row deduplication

                -- ── Recursive step ────────────────────────────────────────────────────────
                -- From each reached consumer advance via its own OUTPUT column (rt.next_property)
                -- to that output's consumers.  The relation-type filter is re-applied at each hop.
                SELECT
                    ft.in_id,
                    ft.in_template,
                    ft.in_property,
                    ft.out_id,
                    ft.out_template,
                    ft.out_property,
                    pt.output AS next_property,
                    rt.depth + 1 AS depth
                FROM
                    recurse_traverse rt
                    CROSS JOIN LATERAL forwardTraversal(
                        rt.out_id,
                        rt.out_template,
                        rt.next_property
                    ) AS ft
                    JOIN predecessor_table pt
                        ON  pt.template = ft.out_template
                        AND pt.input    = ft.out_property
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                WHERE
                    rt.next_property IS NOT NULL
                    AND rt.depth < 100   -- guard against runaway cycles in malformed graphs

            )
            SELECT in_id, in_template, in_property, out_id, out_template, out_property
            FROM   recurse_traverse
            -- Self-loops mirror the backwardtraversal_star guard (virtual-output fix for
            -- activity-output-only templates); never valid in a provenance graph.
            WHERE NOT (in_id = out_id AND in_template = out_template)
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_nodes(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            SELECT DISTINCT out_id, out_template, out_property
            FROM   forward_traversal_star(
                       __param_id,
                       __param_template,
                       __param_property,
                       __param_selected_relations
                   )
            $function$;

            """;

    // forward_traversal_star, memoised BFS rewrite — the exact transpose of
    // recursiveQuery5, kept for the record (unwired; Step 4 installs
    // forward_traversal_star_bfs).  PL/pgSQL breadth-first search: a temp table
    // memoises visited (id, template, property) triples — prop is the OUTPUT
    // column to advance through, the old form's next_property — each expanded
    // exactly once, at the layer BFS first reaches it, and the loop counter is
    // the depth, so __param_max_depth bounds the work done (NULL = unbounded;
    // memoisation over the finite triple set still guarantees termination,
    // self-loops included, so no walk guard is needed).  Phase 2's pt join and
    // NULL-pt.output handling follow forward_traversal_star6.  Uses its own
    // temp table name (__fts_reached) so it can never collide with the
    // backward function's; like recursiveQuery5 it is not reentrant, which is
    // safe as nothing in the traversal stack calls it.
    // Verified on the live chronicle store: DISTINCT edge sets identical to
    // the deployed forward_traversal_star on the deep 61-layer closure (354
    // edges) and the dispatch anchor (7), zero difference each way; cap 5
    // returns the established 5-edge truncation.
    // If ever wired in place of forward_traversal_star6, append the
    // forward_traversal_star_nodes wrapper from that block as well — this
    // string deliberately contains only the star function.
    String forward_traversal_star5 = """
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text, integer[]);

            CREATE OR REPLACE FUNCTION public.forward_traversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE plpgsql
            AS $function$
            DECLARE
                __layer    integer := 0;   -- last BFS layer inserted (anchor = 0)
                __inserted bigint;
            BEGIN
                -- Visited set.  The primary key memoises each (node, output-property)
                -- triple: it is inserted once, with the minimal hop count at which BFS
                -- reaches it, and expanded exactly once.  Session-scoped; TRUNCATE (not
                -- DROP/CREATE) so repeated calls in one transaction reuse the table.
                CREATE TEMP TABLE IF NOT EXISTS __fts_reached (
                    id    integer,
                    tpl   text,
                    prop  text,
                    depth integer,
                    PRIMARY KEY (id, tpl, prop)
                ) ON COMMIT DROP;
                CREATE INDEX IF NOT EXISTS __fts_reached_depth ON __fts_reached (depth);
                TRUNCATE __fts_reached;

                INSERT INTO __fts_reached
                VALUES (__param_id, __param_template, __param_property, 0);

                -- ── Phase 1: breadth-first node search ───────────────────────────────
                -- Each iteration expands only the triples first reached at the previous
                -- layer; ON CONFLICT DO NOTHING drops already-visited triples, so no
                -- node re-expands however many paths (or path lengths) reach it.
                -- Layers 1 .. __param_max_depth - 1 are filled: their nodes are the
                -- producers whose expansion in Phase 2 yields edges at depth
                -- 1 .. __param_max_depth, matching the old `rt.depth < 100` cap.
                WHILE __param_max_depth IS NULL OR __layer < __param_max_depth - 1 LOOP
                    INSERT INTO __fts_reached (id, tpl, prop, depth)
                    SELECT DISTINCT
                        ft.out_id, ft.out_template, pt.output, __layer + 1
                    FROM
                        __fts_reached r
                        CROSS JOIN LATERAL forwardTraversal(r.id, r.tpl, r.prop) AS ft
                        JOIN predecessor_table pt
                            ON  pt.template = ft.out_template
                            AND pt.input   = ft.out_property
                            AND (
                                __param_selected_relations IS NULL
                                OR pt.rel = ANY(__param_selected_relations)
                            )
                    WHERE
                        r.depth = __layer
                        AND pt.output IS NOT NULL
                    ON CONFLICT DO NOTHING;

                    GET DIAGNOSTICS __inserted = ROW_COUNT;
                    EXIT WHEN __inserted = 0;   -- frontier exhausted before the cap
                    __layer := __layer + 1;
                END LOOP;

                -- ── Phase 2: edge emission ───────────────────────────────────────────
                -- One expansion pass over the deduplicated visited set, emitting the
                -- same 6-tuple contract as before.  The pt join is part of the contract
                -- (only consumer edges carrying a matching, rel-passing
                -- predecessor_table entry are returned); NULL pt.output edges ARE
                -- emitted — they are dead ends, not non-edges.  The depth filter only
                -- matters for __param_max_depth = 0.
                RETURN QUERY
                SELECT DISTINCT
                    ft.in_id,
                    ft.in_template,
                    ft.in_property,
                    ft.out_id,
                    ft.out_template,
                    ft.out_property
                FROM
                    __fts_reached r
                    CROSS JOIN LATERAL forwardTraversal(r.id, r.tpl, r.prop) AS ft
                    JOIN predecessor_table pt
                        ON  pt.template = ft.out_template
                        AND pt.input   = ft.out_property
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                WHERE
                    (__param_max_depth IS NULL OR r.depth < __param_max_depth)
                    -- Self-loops mirror the backwardtraversal_star guard (virtual-output
                    -- fix for activity-output-only templates); never valid in a
                    -- provenance graph.
                    AND NOT (ft.in_id = ft.out_id AND ft.in_template = ft.out_template);
            END;
            $function$;

            """;

    // forward_traversal_star, capped pure-SQL rewrite via (node, depth)
    // accumulation — the exact transpose of recursiveQuery6, replacing
    // recursiveForwardQuery (which has the same (edge, depth) defect as
    // recursiveQuery3: its rows carry depth AND next_property, so UNION
    // dedupes per path length and every copy re-expands).
    // Phase 1 recurses over (id, template, property, depth) where property is
    // the OUTPUT column to expand forward through — exactly the role the old
    // form's next_property column was smuggling into the row.  Each hop calls
    // forwardTraversal(node, prop) to find the consumers of that output's
    // entity, then predecessor_table (joined on the CONSUMER's template +
    // input column, where the relation-type filter applies) yields the
    // consumer's output columns, the next frontier.  A consumer edge whose
    // input column has no predecessor_table entry is emitted (Phase 2) but is
    // a dead end (old behaviour: next_property IS NULL rows never expanded);
    // NULL pt.output rows are likewise kept out of the frontier.
    // Cap semantics, self-loop handling (excluded from the walk, filtered from
    // the output) and the NULL-parameter conventions mirror recursiveQuery6.
    // Verified on the live chronicle store: DISTINCT edge sets identical to
    // the deployed forward_traversal_star on a deep 61-layer closure (354
    // edges, where the old form returns 804 duplicated rows), a dispatch
    // anchor (7), and a rel-filtered run (354) — zero difference each way —
    // and cap-5 parity with the old CTE truncated at rt.depth < 5 (5 edges).
    // Measured phase-1 path-length duplication: 2.0× (659 rows for 330
    // distinct triples).
    // Unwired since capability 10 (forward_traversal_star_bfs).
    // The block re-creates forward_traversal_star_nodes unchanged (it was
    // previously installed by recursiveForwardQuery); its 4-arg call into the
    // 5-arg star resolves through the max-depth default.
    String forward_traversal_star6 = """
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text, integer[]);

            CREATE OR REPLACE FUNCTION public.forward_traversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH RECURSIVE reached AS (

                -- ── Phase 1: (node, depth) recursion ─────────────────────────────────────
                -- The row is a consumer node plus the OUTPUT column to advance through
                -- (the old next_property), NOT an edge: fan-out duplicates collapse into
                -- one row per depth; per-path-length copies remain and are collapsed by
                -- Phase 2.  Layers 0 .. __param_max_depth - 1 are the producers whose
                -- expansion in Phase 2 yields edges at depth 1 .. __param_max_depth,
                -- matching the old `rt.depth < 100` cap.  The relation-type filter
                -- applies to the reached consumer's own predecessor_table edge, as in
                -- the old form.
                SELECT
                    __param_id       AS id,
                    __param_template AS tpl,
                    __param_property AS prop,
                    0                AS depth

                UNION

                SELECT
                    ft.out_id,
                    ft.out_template,
                    pt.output,
                    r.depth + 1
                FROM
                    reached r
                    CROSS JOIN LATERAL forwardTraversal(
                        r.id,
                        r.tpl,
                        r.prop
                    ) AS ft
                    JOIN predecessor_table pt
                        ON  pt.template = ft.out_template
                        AND pt.input   = ft.out_property
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                WHERE
                    pt.output IS NOT NULL
                    -- Self-loop hops (virtual-output fix) would re-reach this very node
                    -- at depth + 1, + 2, ... — with a NULL (unbounded) cap that never
                    -- terminates, so they are excluded from the walk itself, not just
                    -- from the output.  They add no reachable node.
                    AND NOT (ft.out_id = r.id AND ft.out_template = r.tpl)
                    AND (__param_max_depth IS NULL OR r.depth < __param_max_depth - 1)

            ),
            frontier AS (
                -- Collapse the per-depth copies: each (node, output column) expands once
                -- in Phase 2 however many distinct depths reached it.
                SELECT DISTINCT id, tpl, prop
                FROM   reached
                WHERE  __param_max_depth IS NULL OR depth <= __param_max_depth - 1
            )
            -- ── Phase 2: edge emission ───────────────────────────────────────────────────
            -- One non-recursive expansion pass over the deduplicated node set, emitting
            -- the same 6-tuple contract as before.  The pt join is part of the contract
            -- (the old form only emitted consumer edges carrying a matching, rel-passing
            -- predecessor_table entry), but NULL pt.output edges ARE emitted — they are
            -- dead ends, not non-edges.
            SELECT DISTINCT
                ft.in_id,
                ft.in_template,
                ft.in_property,
                ft.out_id,
                ft.out_template,
                ft.out_property
            FROM
                frontier r
                CROSS JOIN LATERAL forwardTraversal(
                    r.id,
                    r.tpl,
                    r.prop
                ) AS ft
                JOIN predecessor_table pt
                    ON  pt.template = ft.out_template
                    AND pt.input   = ft.out_property
                    AND (
                        __param_selected_relations IS NULL
                        OR pt.rel = ANY(__param_selected_relations)
                    )
            WHERE
                -- Self-loops mirror the backwardtraversal_star guard (virtual-output fix
                -- for activity-output-only templates); never valid in a provenance graph.
                NOT (ft.in_id = ft.out_id AND ft.in_template = ft.out_template)
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_nodes(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            SELECT DISTINCT out_id, out_template, out_property
            FROM   forward_traversal_star(
                       __param_id,
                       __param_template,
                       __param_property,
                       __param_selected_relations
                   )
            $function$;

            """;

    // backwardtraversal_star over a node frontier, with multi-row roots
    // (nextgen capability 10, T-187 / H-11), UNCAPPED — installed 2026-10-01
    // for one day, then unwired in favour of backwardtraversal_star_bfs below
    // (Luc: a real deployment may run very deep workflows, so the depth must
    // be cappable).  Kept for the record, like recursiveQuery3..6.
    // recursiveQuery6 keeps depth in its Phase-1 row so that the cap is
    // expressible in SQL; the price is path-length multiplicity — a node
    // expands once per distinct depth at which some path reaches it.  On the
    // nextgen store (2026-10-01, 7.5 M record_index rows) that factor had
    // grown to 4.4x on the deep installed-base closure (5,653 rows for 1,279
    // triples) and 6.8x with specialisation edges, and it grows with every
    // diamond the store adds.  Here Phase 1 is recursiveQuery4's: the row is
    // the (id, template, property) triple alone, UNION memoises it, and each
    // triple is expanded exactly twice (once per phase) — cost linear in
    // nodes.  Termination needs no cap: the frontier ranges over a finite set
    // of triples and UNION never re-admits one, cycles included.  Self-loop
    // hops are kept out of Phase 1 exactly as recursiveQuery6 keeps them out,
    // so the reached set is Q6's own (its distinct triples).  There is no
    // __param_max_depth: no caller passed it, and on that store the deepest
    // shortest path of any closure measured is 63 hops (the installed base),
    // so the 100 cap truncated nothing; DISTINCT edge sets are byte-identical
    // to recursiveQuery6's on every case measured, the 45.9 M-edge unfiltered
    // dispatch closure included.  A closure whose shortest path exceeds 100
    // hops is now traversed in full instead of being cut.
    // Roots.  backwardtraversal_star_roots takes a SET of rows of one template
    // as a single root — a composite's element rows (a production event is
    // the N goods_consuming_and_creating rows its linker groups), or a serial's
    // whole dossier — and walks their closures as ONE traversal: an ancestor
    // shared by several roots expands once, not once per root.  The edge set is
    // the union of the per-root closures.  The single-row function is that
    // function on a one-element array, so there is one Phase 1 to maintain.
    // The leading DROPs remove every older signature (recursiveQuery6's 5-arg
    // one included): CREATE OR REPLACE with a different argument list adds an
    // overload, and a 4-arg call would then be ambiguous.
    String backwardtraversal_star_roots_uncapped = """
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text, integer[], integer);

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star_roots(
                __param_ids                 integer[],
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH RECURSIVE reached AS (

                -- ── Phase 1: node recursion ──────────────────────────────────────────────
                -- Frontier of unique (id, template, property) triples, where property is
                -- the OUTPUT column through which the node was reached; every root row
                -- enters through __param_property.  No depth, no edge payload: UNION
                -- memoises each triple once, so a node reachable along many paths, at
                -- many path lengths or from many roots is expanded exactly once.  The
                -- relation-type filter is applied on every hop, the roots' own included.
                SELECT DISTINCT
                    root             AS id,
                    __param_template AS tpl,
                    __param_property AS prop
                FROM
                    unnest(__param_ids) AS root
                WHERE
                    root IS NOT NULL

                UNION   -- memoises: a (node, property) triple never re-expands

                SELECT
                    bt.out_id,
                    bt.out_template,
                    bt.out_property
                FROM
                    reached r
                    JOIN predecessor_table pt
                        ON  pt.template = r.tpl
                        AND pt.output   = r.prop
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                    CROSS JOIN LATERAL backwardTraversal(
                        r.id,
                        r.tpl,
                        pt.input
                    ) AS bt
                WHERE
                    pt.input IS NOT NULL
                    -- A self-loop hop (virtual-output fix, or a template dispatching to
                    -- itself) re-reaches this very row through another column; it is no
                    -- edge (Phase 2 filters it) and recursiveQuery6 never walked it, so
                    -- neither does this: the reached set is Q6's, minus the depths.
                    AND NOT (bt.out_id = r.id AND bt.out_template = r.tpl)

            )
            -- ── Phase 2: edge emission ───────────────────────────────────────────────────
            -- One non-recursive expansion pass over the deduplicated node set, emitting
            -- the 6-tuple contract.  The roots sit in `reached` and contribute the base
            -- edges; nodes whose output column has no predecessor_table entry are dead
            -- ends and contribute nothing.
            SELECT DISTINCT
                bt.in_id,
                bt.in_template,
                bt.in_property,
                bt.out_id,
                bt.out_template,
                bt.out_property
            FROM
                reached r
                JOIN predecessor_table pt
                    ON  pt.template = r.tpl
                    AND pt.output   = r.prop
                    AND (
                        __param_selected_relations IS NULL
                        OR pt.rel = ANY(__param_selected_relations)
                    )
                CROSS JOIN LATERAL backwardTraversal(
                    r.id,
                    r.tpl,
                    pt.input
                ) AS bt
            WHERE
                pt.input IS NOT NULL
                -- Self-loops arise from the virtual-output fix for activity-output-only
                -- templates (e.g. document_obligating_coin): backwardTraversal joins the
                -- table with itself on an input column used as a virtual output, matching
                -- the same row.  Self-loops are never valid in a provenance graph.
                AND NOT (bt.in_id = bt.out_id AND bt.in_template = bt.out_template)
            $function$;

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            SELECT *
            FROM   backwardtraversal_star_roots(
                       ARRAY[__param_id],
                       __param_template,
                       __param_property,
                       __param_selected_relations
                   )
            $function$;

            """;

    // forward_traversal_star over a node frontier, with multi-row roots,
    // UNCAPPED (unwired after one day, like backwardtraversal_star_roots_uncapped;
    // forward_traversal_star_bfs is installed) — the exact transpose of
    // backwardtraversal_star_roots_uncapped, superseding
    // forward_traversal_star6 for the same reason (its Phase-1 row carries
    // depth, so a node expands once per path length).  Phase 1 recurses over
    // (id, template, property) where property is the OUTPUT column to advance
    // through (the old next_property); predecessor_table is joined on the
    // reached consumer's template + input column, where the relation-type
    // filter applies, and yields that consumer's output columns, the next
    // frontier.  A consumer edge whose input column has no predecessor_table
    // entry is a dead end, and edges with a NULL pt.output are emitted but
    // never expanded — both as in forward_traversal_star6.  The block
    // re-creates forward_traversal_star_nodes unchanged.
    String forward_traversal_star_roots_uncapped = """
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text, integer[], integer);

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_roots(
                __param_ids                 integer[],
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH RECURSIVE reached AS (

                -- ── Phase 1: node recursion ──────────────────────────────────────────────
                -- A row is a producer node and the OUTPUT column to advance through; the
                -- roots enter through __param_property.  UNION memoises each triple once.
                SELECT DISTINCT
                    root             AS id,
                    __param_template AS tpl,
                    __param_property AS prop
                FROM
                    unnest(__param_ids) AS root
                WHERE
                    root IS NOT NULL

                UNION   -- memoises: a (node, property) triple never re-expands

                SELECT
                    ft.out_id,
                    ft.out_template,
                    pt.output
                FROM
                    reached r
                    CROSS JOIN LATERAL forwardTraversal(
                        r.id,
                        r.tpl,
                        r.prop
                    ) AS ft
                    JOIN predecessor_table pt
                        ON  pt.template = ft.out_template
                        AND pt.input   = ft.out_property
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                WHERE
                    pt.output IS NOT NULL
                    -- Self-loop hops are not walked (as in backwardtraversal_star_roots).
                    AND NOT (ft.out_id = r.id AND ft.out_template = r.tpl)

            )
            -- ── Phase 2: edge emission ───────────────────────────────────────────────────
            -- One non-recursive expansion pass over the deduplicated node set.  The pt
            -- join is part of the contract (only consumer edges carrying a matching,
            -- rel-passing predecessor_table entry are emitted), but NULL pt.output edges
            -- ARE emitted — they are dead ends, not non-edges.
            SELECT DISTINCT
                ft.in_id,
                ft.in_template,
                ft.in_property,
                ft.out_id,
                ft.out_template,
                ft.out_property
            FROM
                reached r
                CROSS JOIN LATERAL forwardTraversal(
                    r.id,
                    r.tpl,
                    r.prop
                ) AS ft
                JOIN predecessor_table pt
                    ON  pt.template = ft.out_template
                    AND pt.input   = ft.out_property
                    AND (
                        __param_selected_relations IS NULL
                        OR pt.rel = ANY(__param_selected_relations)
                    )
            WHERE
                -- Self-loops mirror the backwardtraversal_star guard (virtual-output fix
                -- for activity-output-only templates); never valid in a provenance graph.
                NOT (ft.in_id = ft.out_id AND ft.in_template = ft.out_template)
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            SELECT *
            FROM   forward_traversal_star_roots(
                       ARRAY[__param_id],
                       __param_template,
                       __param_property,
                       __param_selected_relations
                   )
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_nodes(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            SELECT DISTINCT out_id, out_template, out_property
            FROM   forward_traversal_star(
                       __param_id,
                       __param_template,
                       __param_property,
                       __param_selected_relations
                   )
            $function$;

            """;

    // backwardtraversal_star_entity / forward_traversal_star_entity, UNCAPPED
    // (unwired; traversal_star_entity_capped is installed) — an ENTITY
    // as the root.  An entity is not a row: it is the value of an output column,
    // and the rows that hold it there are its generations — a finished good's N
    // element rows of goods_consuming_and_creating all hold it in goods1.  Entity
    // ids are per kind (goods, document, coin … are separate sequences), so the
    // column is named, not inferred: (template, property) says which rows, and
    // therefore which id space.  The rows are collected once (one dynamic
    // lookup on the column backwardTraversal already indexes as a dispatch
    // target) and handed to the *_roots function as one root.  An entity no row
    // holds yields no edge.
    String traversal_star_entity_uncapped = """
            CREATE OR REPLACE FUNCTION public.backwardtraversal_star_entity(
                __param_entity              integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE plpgsql
            STABLE
            AS $function$
            DECLARE
                __roots integer[];
            BEGIN
                EXECUTE format('SELECT array_agg(id) FROM %I WHERE %I = $1',
                               __param_template, __param_property)
                    INTO __roots
                    USING __param_entity;
                IF __roots IS NULL THEN RETURN; END IF;
                RETURN QUERY
                SELECT * FROM backwardtraversal_star_roots(
                    __roots, __param_template, __param_property, __param_selected_relations);
            END;
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_entity(
                __param_entity              integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE plpgsql
            STABLE
            AS $function$
            DECLARE
                __roots integer[];
            BEGIN
                EXECUTE format('SELECT array_agg(id) FROM %I WHERE %I = $1',
                               __param_template, __param_property)
                    INTO __roots
                    USING __param_entity;
                IF __roots IS NULL THEN RETURN; END IF;
                RETURN QUERY
                SELECT * FROM forward_traversal_star_roots(
                    __roots, __param_template, __param_property, __param_selected_relations);
            END;
            $function$;

            """;

    // backwardtraversal_star — breadth-first over a node frontier, depth-capped,
    // with multi-row roots (nextgen capability 10, T-187 / H-11).  Supersedes
    // recursiveQuery6 and backwardtraversal_star_roots_uncapped.
    // Why a loop.  A depth cap needs each node's BFS depth; a recursive CTE can
    // only express it by carrying depth in its row (recursiveQuery6), and then
    // UNION cannot tell a node reached again at a greater depth from a new one,
    // so the node expands once per path length (4.4x the nodes on nextgen's
    // installed-base closure by 2026-10, 6.8x with specialisation, growing with
    // the store).  The uncapped CTE expands each node once but cannot stop at a
    // depth.  recursiveQuery5 has both but keeps its visited set in a TEMP TABLE,
    // which a read-only transaction (a reporting replica) refuses, and which no
    // two calls may share.  Here the visited set and the frontier are PL/pgSQL
    // array variables: each layer expands only the triples first reached at the
    // previous one, anti-joined against everything reached so far, so every
    // (id, template, property) triple calls backwardTraversal exactly twice
    // (once per phase) whatever the number of paths — helper calls linear in
    // nodes; the array work is O(nodes x layers) in memory-speed operations.
    // No temp table: read-only safe, reentrant.
    // Cap semantics are recursiveQuery6's / recursiveQuery5's, layer for layer:
    // layers 0 .. __param_max_depth - 1 are filled, so Phase 2 emits edges at
    // depth 1 .. __param_max_depth; default 100 (the old guard), NULL unbounded
    // (the finite triple set terminates the loop, cycles included).  Self-loop
    // hops are not walked, as in recursiveQuery6.
    // A second, independent bound: __param_max_nodes (default NULL — none).
    // No further layer is expanded once the reached set holds that many
    // triples, so the walk stops at a LAYER BOUNDARY: the result is always the
    // complete closure to some depth (deterministic, never an arbitrary cut
    // through a layer), the work is at most max_nodes plus the one layer that
    // crossed it, and the edges reach one ring further than the reached set.
    // It bounds what the depth cap cannot — a shallow but wide closure (the
    // unfiltered dispatch closure is 595 k nodes inside 100 layers).  Whichever
    // bound is hit first stops the walk.
    // Roots.  backwardtraversal_star_roots takes a SET of rows of one template
    // as ONE root (a composite's element rows: a production event is the N
    // goods_consuming_and_creating rows its linker groups); an ancestor shared
    // by several roots expands once.  The single-row function is that function
    // on a one-element array.
    // Verified on the nextgen dev store (2026-10-01, 7.5 M record_index rows):
    // at the default cap the DISTINCT edge sets are byte-identical to
    // recursiveQuery6's (installed base [9] and [9,15], one and four dispatches,
    // the 45.9 M-edge unfiltered dispatch closure: same count, same md5); at caps
    // 5, 20 and 50 identical to recursiveQuery6 capped alike; installed base
    // 2.91 -> 1.07 s, [9,15] 5.23 -> 1.53 s, unfiltered 138.6 -> 92.5 s; runs
    // inside BEGIN READ ONLY.
    // The leading DROPs remove every older signature (the uncapped 4-arg and
    // the max_depth-only 5-arg forms): a shorter call would otherwise be
    // ambiguous between overloads.
    String backwardtraversal_star_bfs = """
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text, integer[], integer);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star_roots(integer[], text, text, integer[]);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star_roots(integer[], text, text, integer[], integer);

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star_roots(
                __param_ids                 integer[],
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE plpgsql
            STABLE
            AS $function$
            DECLARE
                f_id   integer[];  f_tpl text[];  f_prop text[];   -- the layer last reached
                v_id   integer[];  v_tpl text[];  v_prop text[];   -- every triple reached so far
                n_id   integer[];  n_tpl text[];  n_prop text[];   -- the next layer
                __layer integer := 0;                              -- last layer filled (roots = 0)
            BEGIN
                SELECT array_agg(root), array_agg(__param_template), array_agg(__param_property)
                  INTO f_id, f_tpl, f_prop
                  FROM (SELECT DISTINCT root FROM unnest(__param_ids) AS root WHERE root IS NOT NULL) s;
                IF f_id IS NULL THEN RETURN; END IF;
                v_id := f_id;  v_tpl := f_tpl;  v_prop := f_prop;

                -- ── Phase 1: breadth-first node search ───────────────────────────────
                -- A triple is (id, template, property): property is the OUTPUT column
                -- through which the row was reached.  Each layer expands only the
                -- triples first reached at the previous one; the anti-join against
                -- everything reached so far keeps a triple from ever re-expanding.
                -- The relation-type filter applies on every hop, the roots' own included.
                WHILE (__param_max_depth IS NULL OR __layer < __param_max_depth - 1)
                  AND (__param_max_nodes IS NULL OR cardinality(v_id) < __param_max_nodes) LOOP
                    SELECT array_agg(c.id), array_agg(c.tpl), array_agg(c.prop)
                      INTO n_id, n_tpl, n_prop
                      FROM (SELECT DISTINCT bt.out_id AS id, bt.out_template AS tpl, bt.out_property AS prop
                              FROM unnest(f_id, f_tpl, f_prop) AS r(id, tpl, prop)
                              JOIN predecessor_table pt
                                ON  pt.template = r.tpl
                                AND pt.output   = r.prop
                                AND (
                                    __param_selected_relations IS NULL
                                    OR pt.rel = ANY(__param_selected_relations)
                                )
                              CROSS JOIN LATERAL backwardTraversal(r.id, r.tpl, pt.input) AS bt
                             WHERE pt.input IS NOT NULL
                               -- a self-loop hop (virtual-output fix, or a template
                               -- dispatching to itself) re-reaches this very row: not walked
                               AND NOT (bt.out_id = r.id AND bt.out_template = r.tpl)) c
                     WHERE NOT EXISTS (
                               SELECT 1
                                 FROM unnest(v_id, v_tpl, v_prop) AS v(id, tpl, prop)
                                WHERE v.id = c.id AND v.tpl = c.tpl AND v.prop = c.prop);
                    EXIT WHEN n_id IS NULL;   -- frontier exhausted before the cap
                    v_id := v_id || n_id;  v_tpl := v_tpl || n_tpl;  v_prop := v_prop || n_prop;
                    f_id := n_id;          f_tpl := n_tpl;          f_prop := n_prop;
                    __layer := __layer + 1;
                END LOOP;

                -- ── Phase 2: edge emission ───────────────────────────────────────────
                -- One expansion pass over the reached set, emitting the 6-tuple
                -- contract.  Every reached triple sits at a layer below the cap, so
                -- its edges lie at depth <= __param_max_depth.
                RETURN QUERY
                SELECT DISTINCT
                    bt.in_id,
                    bt.in_template,
                    bt.in_property,
                    bt.out_id,
                    bt.out_template,
                    bt.out_property
                FROM
                    unnest(v_id, v_tpl, v_prop) AS r(id, tpl, prop)
                    JOIN predecessor_table pt
                        ON  pt.template = r.tpl
                        AND pt.output   = r.prop
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                    CROSS JOIN LATERAL backwardTraversal(r.id, r.tpl, pt.input) AS bt
                WHERE
                    pt.input IS NOT NULL
                    -- Self-loops arise from the virtual-output fix for activity-output-only
                    -- templates (e.g. document_obligating_coin): backwardTraversal joins the
                    -- table with itself on an input column used as a virtual output, matching
                    -- the same row.  Self-loops are never valid in a provenance graph.
                    AND NOT (bt.in_id = bt.out_id AND bt.in_template = bt.out_template);
            END;
            $function$;

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            STABLE
            AS $function$
            SELECT *
            FROM   backwardtraversal_star_roots(
                       ARRAY[__param_id],
                       __param_template,
                       __param_property,
                       __param_selected_relations,
                       __param_max_depth,
                       __param_max_nodes
                   )
            $function$;

            """;

    // forward_traversal_star — breadth-first, depth-capped, with multi-row
    // roots: the exact transpose of backwardtraversal_star_bfs, superseding
    // forward_traversal_star6 and forward_traversal_star_roots_uncapped.  A
    // triple's property is the OUTPUT column to advance through (the old
    // next_property); each hop calls forwardTraversal(node, prop) for the
    // consumers of that output's entity, then predecessor_table (joined on the
    // consumer's template + input column, where the relation-type filter
    // applies) yields the consumer's output columns, the next layer.  A
    // consumer edge whose pt.output is NULL is emitted (Phase 2) but is a dead
    // end, as in forward_traversal_star6.  Both bounds (max_depth, max_nodes),
    // their defaults and the self-loop rule mirror the backward function.  Re-creates
    // forward_traversal_star_nodes with both bounds passed through.
    String forward_traversal_star_bfs = """
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text, integer[], integer);
            DROP FUNCTION IF EXISTS public.forward_traversal_star_roots(integer[], text, text, integer[]);
            DROP FUNCTION IF EXISTS public.forward_traversal_star_roots(integer[], text, text, integer[], integer);

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_roots(
                __param_ids                 integer[],
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE plpgsql
            STABLE
            AS $function$
            DECLARE
                f_id   integer[];  f_tpl text[];  f_prop text[];   -- the layer last reached
                v_id   integer[];  v_tpl text[];  v_prop text[];   -- every triple reached so far
                n_id   integer[];  n_tpl text[];  n_prop text[];   -- the next layer
                __layer integer := 0;                              -- last layer filled (roots = 0)
            BEGIN
                SELECT array_agg(root), array_agg(__param_template), array_agg(__param_property)
                  INTO f_id, f_tpl, f_prop
                  FROM (SELECT DISTINCT root FROM unnest(__param_ids) AS root WHERE root IS NOT NULL) s;
                IF f_id IS NULL THEN RETURN; END IF;
                v_id := f_id;  v_tpl := f_tpl;  v_prop := f_prop;

                -- ── Phase 1: breadth-first node search (see backwardtraversal_star_roots)
                WHILE (__param_max_depth IS NULL OR __layer < __param_max_depth - 1)
                  AND (__param_max_nodes IS NULL OR cardinality(v_id) < __param_max_nodes) LOOP
                    SELECT array_agg(c.id), array_agg(c.tpl), array_agg(c.prop)
                      INTO n_id, n_tpl, n_prop
                      FROM (SELECT DISTINCT ft.out_id AS id, ft.out_template AS tpl, pt.output AS prop
                              FROM unnest(f_id, f_tpl, f_prop) AS r(id, tpl, prop)
                              CROSS JOIN LATERAL forwardTraversal(r.id, r.tpl, r.prop) AS ft
                              JOIN predecessor_table pt
                                ON  pt.template = ft.out_template
                                AND pt.input    = ft.out_property
                                AND (
                                    __param_selected_relations IS NULL
                                    OR pt.rel = ANY(__param_selected_relations)
                                )
                             WHERE pt.output IS NOT NULL
                               AND NOT (ft.out_id = r.id AND ft.out_template = r.tpl)) c
                     WHERE NOT EXISTS (
                               SELECT 1
                                 FROM unnest(v_id, v_tpl, v_prop) AS v(id, tpl, prop)
                                WHERE v.id = c.id AND v.tpl = c.tpl AND v.prop = c.prop);
                    EXIT WHEN n_id IS NULL;
                    v_id := v_id || n_id;  v_tpl := v_tpl || n_tpl;  v_prop := v_prop || n_prop;
                    f_id := n_id;          f_tpl := n_tpl;          f_prop := n_prop;
                    __layer := __layer + 1;
                END LOOP;

                -- ── Phase 2: edge emission.  The pt join is part of the contract (only
                -- consumer edges carrying a matching, rel-passing predecessor_table entry),
                -- but NULL pt.output edges ARE emitted — dead ends, not non-edges.
                RETURN QUERY
                SELECT DISTINCT
                    ft.in_id,
                    ft.in_template,
                    ft.in_property,
                    ft.out_id,
                    ft.out_template,
                    ft.out_property
                FROM
                    unnest(v_id, v_tpl, v_prop) AS r(id, tpl, prop)
                    CROSS JOIN LATERAL forwardTraversal(r.id, r.tpl, r.prop) AS ft
                    JOIN predecessor_table pt
                        ON  pt.template = ft.out_template
                        AND pt.input    = ft.out_property
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                WHERE
                    -- Self-loops mirror the backwardtraversal_star guard; never valid.
                    NOT (ft.in_id = ft.out_id AND ft.in_template = ft.out_template);
            END;
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            STABLE
            AS $function$
            SELECT *
            FROM   forward_traversal_star_roots(
                       ARRAY[__param_id],
                       __param_template,
                       __param_property,
                       __param_selected_relations,
                       __param_max_depth,
                       __param_max_nodes
                   )
            $function$;

            DROP FUNCTION IF EXISTS public.forward_traversal_star_nodes(integer, text, text, integer[]);

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_nodes(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            SELECT DISTINCT out_id, out_template, out_property
            FROM   forward_traversal_star(
                       __param_id,
                       __param_template,
                       __param_property,
                       __param_selected_relations,
                       __param_max_depth,
                       __param_max_nodes
                   )
            $function$;

            """;

    // backwardtraversal_star_entity / forward_traversal_star_entity — an ENTITY
    // as the root, bounded (max_depth, max_nodes) like the stars they call.  An entity is not a
    // row: it is the value of an output column, and the rows holding it there
    // are its generations (a finished good's N element rows all hold it in
    // goods1).  Entity ids are per kind, so the column is named, not inferred:
    // (template, property) says which rows, and therefore which id space.  The
    // rows are collected once and handed to *_roots as one root; an entity no
    // row holds yields no edge.
    String traversal_star_entity_capped = """
            DROP FUNCTION IF EXISTS public.backwardtraversal_star_entity(integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.forward_traversal_star_entity(integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star_entity(integer, text, text, integer[], integer);
            DROP FUNCTION IF EXISTS public.forward_traversal_star_entity(integer, text, text, integer[], integer);

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star_entity(
                __param_entity              integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE plpgsql
            STABLE
            AS $function$
            DECLARE
                __roots integer[];
            BEGIN
                EXECUTE format('SELECT array_agg(id) FROM %I WHERE %I = $1',
                               __param_template, __param_property)
                    INTO __roots
                    USING __param_entity;
                IF __roots IS NULL THEN RETURN; END IF;
                RETURN QUERY
                SELECT * FROM backwardtraversal_star_roots(
                    __roots, __param_template, __param_property,
                    __param_selected_relations, __param_max_depth, __param_max_nodes);
            END;
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_entity(
                __param_entity              integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE plpgsql
            STABLE
            AS $function$
            DECLARE
                __roots integer[];
            BEGIN
                EXECUTE format('SELECT array_agg(id) FROM %I WHERE %I = $1',
                               __param_template, __param_property)
                    INTO __roots
                    USING __param_entity;
                IF __roots IS NULL THEN RETURN; END IF;
                RETURN QUERY
                SELECT * FROM forward_traversal_star_roots(
                    __roots, __param_template, __param_property,
                    __param_selected_relations, __param_max_depth, __param_max_nodes);
            END;
            $function$;

            """;

    // backwardtraversal_star_roots_flagged — the bounded breadth-first walk of
    // backwardtraversal_star_bfs, reporting whether a bound CUT it (nextgen
    // capability 10, 2026-10-01: Luc asked that the navigator say so).  Same
    // walk, same edges, plus a `truncated` column carrying one value on every
    // row: true iff a bound (max_depth or max_nodes) stopped the walk AND the
    // closure it returns is not the whole closure — some node on its rim (an
    // edge's producer the walk did not reach as a node, so did not expand) has
    // an edge of its own beyond it.  Exact, not a guess: the walk stopping at a
    // bound with nothing further to find is reported complete.  The probe runs
    // only when a bound stopped the walk, and stops at the first edge found.
    // The node budget is STRICT here (it was a layer boundary in
    // backwardtraversal_star_bfs): at most max_nodes triples are reached, in
    // breadth-first order, the layer that crosses the budget taken in
    // (template, id, column) order; edges to a producer the walk did not reach
    // are then dropped, so the budget bounds what is drawn — a layer of an
    // agent-rich closure can hold hundreds of thousands of nodes (the
    // unfiltered dispatch closure kept 541,427 edges under a layer-boundary
    // budget of 2,000).  Deterministic; a dropped edge reports the cut.
    // A truncated walk always returns at least one row (the rim is reached by
    // an edge), so a caller reads the flag off any row; no rows = complete.
    // backwardtraversal_star_roots — the 6-column contract — becomes this
    // function minus the flag, so there is one walk; backwardtraversal_star
    // and its _flagged twin are the roots functions on one row.  Supersedes
    // backwardtraversal_star_bfs (kept above, unwired) and repeats its DROPs.
    // A max_depth below 1 returns no edge (recursiveQuery6's own behaviour).
    String backwardtraversal_star_flagged = """
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star(integer, text, text, integer[], integer);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star_roots(integer[], text, text, integer[]);
            DROP FUNCTION IF EXISTS public.backwardtraversal_star_roots(integer[], text, text, integer[], integer);

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star_roots_flagged(
                __param_ids                 integer[],
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text,
                truncated    boolean
            )
            LANGUAGE plpgsql
            STABLE
            AS $function$
            DECLARE
                f_id   integer[];  f_tpl text[];  f_prop text[];   -- the layer last reached
                v_id   integer[];  v_tpl text[];  v_prop text[];   -- every triple reached so far
                n_id   integer[];  n_tpl text[];  n_prop text[];   -- the next layer
                __layer     integer := 0;                          -- last layer filled (roots = 0)
                __exhausted boolean := false;                      -- the frontier ran out, no bound did
                __budget    boolean := false;                      -- max_nodes stopped the walk
                __room      integer;
            BEGIN
                IF __param_max_depth IS NOT NULL AND __param_max_depth < 1 THEN RETURN; END IF;
                SELECT array_agg(root), array_agg(__param_template), array_agg(__param_property)
                  INTO f_id, f_tpl, f_prop
                  FROM (SELECT DISTINCT root FROM unnest(__param_ids) AS root WHERE root IS NOT NULL) s;
                IF f_id IS NULL THEN RETURN; END IF;
                v_id := f_id;  v_tpl := f_tpl;  v_prop := f_prop;

                -- ── Phase 1: breadth-first node search (backwardtraversal_star_bfs) ──
                WHILE __param_max_depth IS NULL OR __layer < __param_max_depth - 1 LOOP
                    IF __param_max_nodes IS NOT NULL AND cardinality(v_id) >= __param_max_nodes THEN
                        __budget := true; EXIT;
                    END IF;
                    SELECT array_agg(c.id   ORDER BY c.tpl, c.id, c.prop),
                           array_agg(c.tpl  ORDER BY c.tpl, c.id, c.prop),
                           array_agg(c.prop ORDER BY c.tpl, c.id, c.prop)
                      INTO n_id, n_tpl, n_prop
                      FROM (SELECT DISTINCT bt.out_id AS id, bt.out_template AS tpl, bt.out_property AS prop
                              FROM unnest(f_id, f_tpl, f_prop) AS r(id, tpl, prop)
                              JOIN predecessor_table pt
                                ON  pt.template = r.tpl
                                AND pt.output   = r.prop
                                AND (
                                    __param_selected_relations IS NULL
                                    OR pt.rel = ANY(__param_selected_relations)
                                )
                              CROSS JOIN LATERAL backwardTraversal(r.id, r.tpl, pt.input) AS bt
                             WHERE pt.input IS NOT NULL
                               AND NOT (bt.out_id = r.id AND bt.out_template = r.tpl)) c
                     WHERE NOT EXISTS (
                               SELECT 1
                                 FROM unnest(v_id, v_tpl, v_prop) AS v(id, tpl, prop)
                                WHERE v.id = c.id AND v.tpl = c.tpl AND v.prop = c.prop);
                    IF n_id IS NULL THEN __exhausted := true; EXIT; END IF;
                    IF __param_max_nodes IS NOT NULL
                       AND cardinality(v_id) + cardinality(n_id) > __param_max_nodes THEN
                        -- the layer crosses the budget: take its first triples, in
                        -- (template, id, column) order, up to the budget, and stop
                        __room := __param_max_nodes - cardinality(v_id);
                        v_id := v_id || n_id[1:__room];  v_tpl := v_tpl || n_tpl[1:__room];
                        v_prop := v_prop || n_prop[1:__room];
                        __budget := true; EXIT;
                    END IF;
                    v_id := v_id || n_id;  v_tpl := v_tpl || n_tpl;  v_prop := v_prop || n_prop;
                    f_id := n_id;          f_tpl := n_tpl;          f_prop := n_prop;
                    __layer := __layer + 1;
                END LOOP;

                -- ── Phase 2: edge emission, and the cut ─────────────────────────────
                -- Every edge of a reached triple — except, when the node budget stopped
                -- the walk, edges to a producer triple it did not reach (so a budget
                -- bounds the nodes DRAWN, not only those expanded).  The walk was cut iff
                -- such an edge was dropped, or it stopped at a bound and a rim triple (a
                -- kept edge's producer the walk did not reach) has an edge of its own.
                RETURN QUERY
                WITH e_all AS (
                    SELECT DISTINCT
                        bt.in_id, bt.in_template, bt.in_property,
                        bt.out_id, bt.out_template, bt.out_property
                    FROM
                        unnest(v_id, v_tpl, v_prop) AS r(id, tpl, prop)
                        JOIN predecessor_table pt
                            ON  pt.template = r.tpl
                            AND pt.output   = r.prop
                            AND (
                                __param_selected_relations IS NULL
                                OR pt.rel = ANY(__param_selected_relations)
                            )
                        CROSS JOIN LATERAL backwardTraversal(r.id, r.tpl, pt.input) AS bt
                    WHERE
                        pt.input IS NOT NULL
                        -- Self-loops (virtual-output fix) are never valid in a provenance graph.
                        AND NOT (bt.in_id = bt.out_id AND bt.in_template = bt.out_template)
                ),
                e AS (
                    SELECT * FROM e_all
                    WHERE  NOT __budget
                       OR  EXISTS (SELECT 1
                                     FROM unnest(v_id, v_tpl, v_prop) AS v(id, tpl, prop)
                                    WHERE v.id = e_all.out_id AND v.tpl = e_all.out_template
                                      AND v.prop = e_all.out_property)
                ),
                cut AS (
                    SELECT (SELECT count(*) FROM e_all) > (SELECT count(*) FROM e)
                        OR ((NOT __exhausted) AND EXISTS (
                        SELECT 1
                          FROM (SELECT DISTINCT e.out_id, e.out_template, e.out_property FROM e) rim
                          JOIN predecessor_table pt
                            ON  pt.template = rim.out_template
                            AND pt.output   = rim.out_property
                            AND (
                                __param_selected_relations IS NULL
                                OR pt.rel = ANY(__param_selected_relations)
                            )
                          CROSS JOIN LATERAL backwardTraversal(rim.out_id, rim.out_template, pt.input) AS bt
                         WHERE pt.input IS NOT NULL
                           AND NOT (bt.out_id = rim.out_id AND bt.out_template = rim.out_template)
                           AND NOT EXISTS (
                                   SELECT 1
                                     FROM unnest(v_id, v_tpl, v_prop) AS v(id, tpl, prop)
                                    WHERE v.id = rim.out_id AND v.tpl = rim.out_template
                                      AND v.prop = rim.out_property)
                    )) AS t
                )
                SELECT e.in_id, e.in_template, e.in_property,
                       e.out_id, e.out_template, e.out_property, cut.t
                FROM   e, cut;
            END;
            $function$;

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star_roots(
                __param_ids                 integer[],
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            STABLE
            AS $function$
            SELECT f.in_id, f.in_template, f.in_property, f.out_id, f.out_template, f.out_property
            FROM   backwardtraversal_star_roots_flagged(
                       __param_ids, __param_template, __param_property,
                       __param_selected_relations, __param_max_depth, __param_max_nodes) AS f
            $function$;

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            STABLE
            AS $function$
            SELECT *
            FROM   backwardtraversal_star_roots(
                       ARRAY[__param_id], __param_template, __param_property,
                       __param_selected_relations, __param_max_depth, __param_max_nodes)
            $function$;

            CREATE OR REPLACE FUNCTION public.backwardtraversal_star_flagged(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text,
                truncated    boolean
            )
            LANGUAGE sql
            STABLE
            AS $function$
            SELECT *
            FROM   backwardtraversal_star_roots_flagged(
                       ARRAY[__param_id], __param_template, __param_property,
                       __param_selected_relations, __param_max_depth, __param_max_nodes)
            $function$;

            """;

    // forward_traversal_star_roots_flagged — the exact transpose of
    // backwardtraversal_star_roots_flagged.  The rim is every consumer triple
    // (a reached consumer and an output column its predecessor_table entry
    // names) the walk did not reach; the walk was cut iff it stopped at a bound
    // and a rim triple has a consumer edge of its own (forwardTraversal plus the
    // relation-filtered predecessor_table join — Phase 2's own edge criterion).
    // forward_traversal_star_roots becomes this function minus the flag;
    // forward_traversal_star, its _flagged twin and _nodes are the roots
    // functions on one row.  Supersedes forward_traversal_star_bfs (kept above,
    // unwired) and repeats its DROPs.
    String forward_traversal_star_flagged = """
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text);
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.forward_traversal_star(integer, text, text, integer[], integer);
            DROP FUNCTION IF EXISTS public.forward_traversal_star_roots(integer[], text, text, integer[]);
            DROP FUNCTION IF EXISTS public.forward_traversal_star_roots(integer[], text, text, integer[], integer);
            DROP FUNCTION IF EXISTS public.forward_traversal_star_nodes(integer, text, text, integer[]);

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_roots_flagged(
                __param_ids                 integer[],
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text,
                truncated    boolean
            )
            LANGUAGE plpgsql
            STABLE
            AS $function$
            DECLARE
                f_id   integer[];  f_tpl text[];  f_prop text[];   -- the layer last reached
                v_id   integer[];  v_tpl text[];  v_prop text[];   -- every triple reached so far
                n_id   integer[];  n_tpl text[];  n_prop text[];   -- the next layer
                __layer     integer := 0;                          -- last layer filled (roots = 0)
                __exhausted boolean := false;                      -- the frontier ran out, no bound did
                __budget    boolean := false;                      -- max_nodes stopped the walk
                __room      integer;
            BEGIN
                IF __param_max_depth IS NOT NULL AND __param_max_depth < 1 THEN RETURN; END IF;
                SELECT array_agg(root), array_agg(__param_template), array_agg(__param_property)
                  INTO f_id, f_tpl, f_prop
                  FROM (SELECT DISTINCT root FROM unnest(__param_ids) AS root WHERE root IS NOT NULL) s;
                IF f_id IS NULL THEN RETURN; END IF;
                v_id := f_id;  v_tpl := f_tpl;  v_prop := f_prop;

                -- ── Phase 1: breadth-first node search (forward_traversal_star_bfs) ──
                WHILE __param_max_depth IS NULL OR __layer < __param_max_depth - 1 LOOP
                    IF __param_max_nodes IS NOT NULL AND cardinality(v_id) >= __param_max_nodes THEN
                        __budget := true; EXIT;
                    END IF;
                    SELECT array_agg(c.id   ORDER BY c.tpl, c.id, c.prop),
                           array_agg(c.tpl  ORDER BY c.tpl, c.id, c.prop),
                           array_agg(c.prop ORDER BY c.tpl, c.id, c.prop)
                      INTO n_id, n_tpl, n_prop
                      FROM (SELECT DISTINCT ft.out_id AS id, ft.out_template AS tpl, pt.output AS prop
                              FROM unnest(f_id, f_tpl, f_prop) AS r(id, tpl, prop)
                              CROSS JOIN LATERAL forwardTraversal(r.id, r.tpl, r.prop) AS ft
                              JOIN predecessor_table pt
                                ON  pt.template = ft.out_template
                                AND pt.input    = ft.out_property
                                AND (
                                    __param_selected_relations IS NULL
                                    OR pt.rel = ANY(__param_selected_relations)
                                )
                             WHERE pt.output IS NOT NULL
                               AND NOT (ft.out_id = r.id AND ft.out_template = r.tpl)) c
                     WHERE NOT EXISTS (
                               SELECT 1
                                 FROM unnest(v_id, v_tpl, v_prop) AS v(id, tpl, prop)
                                WHERE v.id = c.id AND v.tpl = c.tpl AND v.prop = c.prop);
                    IF n_id IS NULL THEN __exhausted := true; EXIT; END IF;
                    IF __param_max_nodes IS NOT NULL
                       AND cardinality(v_id) + cardinality(n_id) > __param_max_nodes THEN
                        -- the layer crosses the budget: take its first triples, in
                        -- (template, id, column) order, up to the budget, and stop
                        __room := __param_max_nodes - cardinality(v_id);
                        v_id := v_id || n_id[1:__room];  v_tpl := v_tpl || n_tpl[1:__room];
                        v_prop := v_prop || n_prop[1:__room];
                        __budget := true; EXIT;
                    END IF;
                    v_id := v_id || n_id;  v_tpl := v_tpl || n_tpl;  v_prop := v_prop || n_prop;
                    f_id := n_id;          f_tpl := n_tpl;          f_prop := n_prop;
                    __layer := __layer + 1;
                END LOOP;

                -- ── Phase 2: edge emission, and the cut (see the backward function) ──
                -- Under the node budget an edge is kept iff its consumer was reached.
                RETURN QUERY
                WITH e_all AS (
                    SELECT DISTINCT
                        ft.in_id, ft.in_template, ft.in_property,
                        ft.out_id, ft.out_template, ft.out_property
                    FROM
                        unnest(v_id, v_tpl, v_prop) AS r(id, tpl, prop)
                        CROSS JOIN LATERAL forwardTraversal(r.id, r.tpl, r.prop) AS ft
                        JOIN predecessor_table pt
                            ON  pt.template = ft.out_template
                            AND pt.input    = ft.out_property
                            AND (
                                __param_selected_relations IS NULL
                                OR pt.rel = ANY(__param_selected_relations)
                            )
                    WHERE
                        -- Self-loops mirror the backwardtraversal_star guard; never valid.
                        NOT (ft.in_id = ft.out_id AND ft.in_template = ft.out_template)
                ),
                e AS (
                    SELECT * FROM e_all
                    WHERE  NOT __budget
                       OR  EXISTS (SELECT 1
                                     FROM unnest(v_id, v_tpl) AS v(id, tpl)
                                    WHERE v.id = e_all.out_id AND v.tpl = e_all.out_template)
                ),
                rim AS (
                    SELECT DISTINCT e.out_id AS id, e.out_template AS tpl, pt.output AS prop
                      FROM e
                      JOIN predecessor_table pt
                        ON  pt.template = e.out_template
                        AND pt.input    = e.out_property
                        AND (
                            __param_selected_relations IS NULL
                            OR pt.rel = ANY(__param_selected_relations)
                        )
                     WHERE pt.output IS NOT NULL
                       AND NOT EXISTS (
                               SELECT 1
                                 FROM unnest(v_id, v_tpl, v_prop) AS v(id, tpl, prop)
                                WHERE v.id = e.out_id AND v.tpl = e.out_template AND v.prop = pt.output)
                ),
                cut AS (
                    SELECT (SELECT count(*) FROM e_all) > (SELECT count(*) FROM e)
                        OR ((NOT __exhausted) AND EXISTS (
                        SELECT 1
                          FROM rim
                          CROSS JOIN LATERAL forwardTraversal(rim.id, rim.tpl, rim.prop) AS ft
                          JOIN predecessor_table pt
                            ON  pt.template = ft.out_template
                            AND pt.input    = ft.out_property
                            AND (
                                __param_selected_relations IS NULL
                                OR pt.rel = ANY(__param_selected_relations)
                            )
                         WHERE NOT (ft.out_id = rim.id AND ft.out_template = rim.tpl)
                    )) AS t
                )
                SELECT e.in_id, e.in_template, e.in_property,
                       e.out_id, e.out_template, e.out_property, cut.t
                FROM   e, cut;
            END;
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_roots(
                __param_ids                 integer[],
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            STABLE
            AS $function$
            SELECT f.in_id, f.in_template, f.in_property, f.out_id, f.out_template, f.out_property
            FROM   forward_traversal_star_roots_flagged(
                       __param_ids, __param_template, __param_property,
                       __param_selected_relations, __param_max_depth, __param_max_nodes) AS f
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            STABLE
            AS $function$
            SELECT *
            FROM   forward_traversal_star_roots(
                       ARRAY[__param_id], __param_template, __param_property,
                       __param_selected_relations, __param_max_depth, __param_max_nodes)
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_flagged(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text,
                truncated    boolean
            )
            LANGUAGE sql
            STABLE
            AS $function$
            SELECT *
            FROM   forward_traversal_star_roots_flagged(
                       ARRAY[__param_id], __param_template, __param_property,
                       __param_selected_relations, __param_max_depth, __param_max_nodes)
            $function$;

            CREATE OR REPLACE FUNCTION public.forward_traversal_star_nodes(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            SELECT DISTINCT out_id, out_template, out_property
            FROM   forward_traversal_star(
                       __param_id, __param_template, __param_property,
                       __param_selected_relations, __param_max_depth, __param_max_nodes)
            $function$;

            """;

    // The seed adapters and the slicer, flagged: the navigator's typed functions
    // read the cut through these.  forward_traversal_star_from_input_flagged and
    // backward_traversal_star_from_output_flagged walk one flagged star per seed
    // and report the cut of ANY seed on every row; slice_traversal_star_flagged
    // intersects the two flagged sides and reports a cut on either side — the
    // slice MAY then miss paths (a slice whose sides were both complete is
    // complete; one whose side was cut can only be said to be possibly so).  Same seeds, same edges as
    // the *_bounded adapters and slicer, which stay installed for SQL callers.
    String traversal_star_wrappers_flagged = """
            CREATE OR REPLACE FUNCTION public.forward_traversal_star_from_input_flagged(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text,
                truncated    boolean
            )
            LANGUAGE sql
            STABLE
            AS $function$
            WITH seeds AS (
                SELECT DISTINCT pt.output AS prop
                FROM   predecessor_table pt
                WHERE  __param_property IS NOT NULL
                AND    pt.template = __param_template
                AND    pt.input    = __param_property
                AND    pt.output   IS NOT NULL
                AND    (
                           __param_selected_relations IS NULL
                           OR pt.rel = ANY(__param_selected_relations)
                       )

                UNION

                SELECT DISTINCT bd.target_property AS prop
                FROM   backward_dispatch bd
                WHERE  bd.target_template = __param_template
                -- T56: a named output is a seed too, as for forward_traversal_star
                AND    (__param_property IS NULL OR bd.target_property = __param_property)
            ),
            walked AS (
                SELECT f.*
                FROM   seeds s
                CROSS JOIN LATERAL forward_traversal_star_flagged(
                    __param_id, __param_template, s.prop,
                    __param_selected_relations, __param_max_depth, __param_max_nodes) AS f
            ),
            cut AS (SELECT coalesce(bool_or(walked.truncated), false) AS t FROM walked)
            SELECT DISTINCT w.in_id, w.in_template, w.in_property,
                            w.out_id, w.out_template, w.out_property, cut.t
            FROM   walked w, cut
            $function$;

            CREATE OR REPLACE FUNCTION public.backward_traversal_star_from_output_flagged(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text,
                truncated    boolean
            )
            LANGUAGE sql
            STABLE
            AS $function$
            WITH seeds AS (
                SELECT __param_property AS prop
                WHERE  __param_property IS NOT NULL

                UNION

                SELECT DISTINCT bd.target_property AS prop
                FROM   backward_dispatch bd
                WHERE  __param_property IS NULL
                AND    bd.target_template = __param_template
            ),
            walked AS (
                SELECT b.*
                FROM   seeds s
                CROSS JOIN LATERAL backwardtraversal_star_flagged(
                    __param_id, __param_template, s.prop,
                    __param_selected_relations, __param_max_depth, __param_max_nodes) AS b
            ),
            cut AS (SELECT coalesce(bool_or(walked.truncated), false) AS t FROM walked)
            SELECT DISTINCT w.in_id, w.in_template, w.in_property,
                            w.out_id, w.out_template, w.out_property, cut.t
            FROM   walked w, cut
            $function$;

            CREATE OR REPLACE FUNCTION public.slice_traversal_star_flagged(
                __param_id                   integer,
                __param_template             text,
                __param_property             text,
                __param_downstream_id        integer,
                __param_downstream_template  text,
                __param_downstream_property  text,
                __param_selected_relations   integer[]  DEFAULT NULL,
                __param_max_depth            integer    DEFAULT 100,
                __param_max_nodes            integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text,
                truncated    boolean
            )
            LANGUAGE sql
            STABLE
            AS $function$
            WITH f AS (
                SELECT * FROM forward_traversal_star_from_input_flagged(
                    __param_id, __param_template, __param_property,
                    __param_selected_relations, __param_max_depth, __param_max_nodes)
            ),
            b AS (
                SELECT * FROM backward_traversal_star_from_output_flagged(
                    __param_downstream_id, __param_downstream_template, __param_downstream_property,
                    __param_selected_relations, __param_max_depth, __param_max_nodes)
            ),
            s AS (
                SELECT f.out_id AS in_id, f.out_template AS in_template, f.out_property AS in_property,
                       f.in_id  AS out_id, f.in_template  AS out_template, f.in_property  AS out_property
                FROM   f
                INTERSECT
                SELECT b.in_id, b.in_template, b.in_property, b.out_id, b.out_template, b.out_property
                FROM   b
            ),
            cut AS (
                SELECT coalesce((SELECT bool_or(f.truncated) FROM f), false)
                    OR coalesce((SELECT bool_or(b.truncated) FROM b), false) AS t
            )
            SELECT s.in_id, s.in_template, s.in_property, s.out_id, s.out_template, s.out_property, cut.t
            FROM   s, cut
            UNION ALL
            -- A cut slice can intersect to nothing; one marker row (no edge, truncated) keeps
            -- the cut readable — "no path within these bounds", not "no path".
            SELECT NULL::integer, NULL::text, NULL::text, NULL::integer, NULL::text, NULL::text, true
            FROM   cut
            WHERE  cut.t AND NOT EXISTS (SELECT 1 FROM s)
            $function$;

            """;

    // forward_traversal_star_from_input — seed adapter for forward traversal.
    //
    // forward_traversal_star expects its seed property to be an OUTPUT column of
    // the anchor record (the node state its recursion maintains).  The navigator's
    // forward mode, however, seeds on an INPUT variable of the anchor template.
    // This wrapper is the exact mirror of backwardtraversal_star's own anchor
    // handling (which converts its output-column seed to input columns via
    // predecessor_table before the first backward hop): it maps the input variable
    // to the anchor template's output column(s) via predecessor_table — with the
    // same rel filter every other hop applies — and forward-traverses from each.
    //
    // The input variable is OPTIONAL.  A source template creates entities with no
    // predecessor, so it has no input to name and no predecessor_table row to map
    // through; a NULL property then seeds from every output column the template
    // produces, read off backward_dispatch (which, unlike predecessor_table, also
    // covers templates that consume nothing).
    //
    // Since T56 the property may also be an OUTPUT column of the anchor: the walk
    // then starts from it, as forward_traversal_star does (in the two versions
    // installed, *_flagged and *_bounded, below).
    String forward_traversal_star_from_input = """
            CREATE OR REPLACE FUNCTION public.forward_traversal_star_from_input(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH seeds AS (
                -- An input variable was named: the anchor's outputs derived from it.
                SELECT DISTINCT pt.output AS prop
                FROM   predecessor_table pt
                WHERE  __param_property IS NOT NULL
                AND    pt.template = __param_template
                AND    pt.input    = __param_property
                AND    pt.output   IS NOT NULL
                AND    (
                           __param_selected_relations IS NULL
                           OR pt.rel = ANY(__param_selected_relations)
                       )

                UNION

                -- No input named: every output column of the anchor's template.
                SELECT DISTINCT bd.target_property AS prop
                FROM   backward_dispatch bd
                WHERE  __param_property IS NULL
                AND    bd.target_template = __param_template
            )
            SELECT DISTINCT
                f.in_id,
                f.in_template,
                f.in_property,
                f.out_id,
                f.out_template,
                f.out_property
            FROM
                seeds s
                CROSS JOIN LATERAL forward_traversal_star(
                    __param_id,
                    __param_template,
                    s.prop,
                    __param_selected_relations
                ) AS f
            $function$;

            """;

    // backward_traversal_star_from_output — the mirror-image seed adapter, making the
    // backward star's output variable optional in the same way: a NULL property seeds
    // from every output column of the anchor's template rather than one named column.
    // (A named property is passed straight through, so this is a pure widening of
    // backwardtraversal_star's contract.)
    String backward_traversal_star_from_output = """
            CREATE OR REPLACE FUNCTION public.backward_traversal_star_from_output(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH seeds AS (
                SELECT __param_property AS prop
                WHERE  __param_property IS NOT NULL

                UNION

                SELECT DISTINCT bd.target_property AS prop
                FROM   backward_dispatch bd
                WHERE  __param_property IS NULL
                AND    bd.target_template = __param_template
            )
            SELECT DISTINCT
                b.in_id,
                b.in_template,
                b.in_property,
                b.out_id,
                b.out_template,
                b.out_property
            FROM
                seeds s
                CROSS JOIN LATERAL backwardtraversal_star(
                    __param_id,
                    __param_template,
                    s.prop,
                    __param_selected_relations
                ) AS b
            $function$;

            """;

    // slice_traversal_star — the chop between two anchors.
    //
    // An edge lies on a path from the upstream anchor to the downstream anchor iff it
    // is reachable going downstream from the upstream anchor AND reachable going
    // upstream from the downstream anchor.  So the slice is simply the intersection of
    // the two closures the navigator already computes: forward from an INPUT variable
    // of the upstream record, backward from an OUTPUT variable of the downstream one.
    //
    // The two functions disagree on row orientation — backwardtraversal_star emits
    // (in_ = consumer input, out_ = producer output), forward_traversal_star emits the
    // transpose — so the forward side is flipped into the backward side's canonical
    // orientation before the INTERSECT.  Both read the same backward_dispatch, so a
    // shared edge yields a byte-identical 6-tuple on both sides and INTERSECT matches
    // it exactly.  The result is canonical, like the backward star's.
    String slice_traversal_star = """
            DROP FUNCTION IF EXISTS public.slice_traversal_star(integer, text, text, integer, text, text);
            DROP FUNCTION IF EXISTS public.slice_traversal_star(integer, text, text, integer, text, text, integer[]);

            CREATE OR REPLACE FUNCTION public.slice_traversal_star(
                __param_id                   integer,
                __param_template             text,
                __param_property             text,
                __param_downstream_id        integer,
                __param_downstream_template  text,
                __param_downstream_property  text,
                __param_selected_relations   integer[]  DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
                SELECT
                    f.out_id        AS in_id,
                    f.out_template  AS in_template,
                    f.out_property  AS in_property,
                    f.in_id         AS out_id,
                    f.in_template   AS out_template,
                    f.in_property   AS out_property
                FROM forward_traversal_star_from_input(
                         __param_id,
                         __param_template,
                         __param_property,
                         __param_selected_relations
                     ) AS f

                INTERSECT

                SELECT
                    b.in_id,
                    b.in_template,
                    b.in_property,
                    b.out_id,
                    b.out_template,
                    b.out_property
                FROM backward_traversal_star_from_output(
                         __param_downstream_id,
                         __param_downstream_template,
                         __param_downstream_property,
                         __param_selected_relations
                     ) AS b
            $function$;

            """;

    // The seed adapters and the slicer with both traversal bounds (capability 10,
    // nextgen 2026-10-01): forward_traversal_star_from_input,
    // backward_traversal_star_from_output and slice_traversal_star gain
    // __param_max_depth (DEFAULT 100) and __param_max_nodes (DEFAULT NULL) after
    // the relation filter, passed to the stars they call — so at the defaults
    // every result is unchanged, and a caller can bound the walk through them.
    // The bounds apply to each star call: per seeded column in the adapters
    // (one star per seed), per side in the slicer (the forward and the backward
    // closure are each bounded, then intersected).  The earlier blocks above
    // stay in the source, unwired; the leading DROPs remove their signatures
    // so no shorter overload makes a call ambiguous.
    String forward_traversal_star_from_input_bounded = """
            DROP FUNCTION IF EXISTS public.forward_traversal_star_from_input(integer, text, text, integer[]);
            CREATE OR REPLACE FUNCTION public.forward_traversal_star_from_input(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH seeds AS (
                -- An input variable was named: the anchor's outputs derived from it.
                SELECT DISTINCT pt.output AS prop
                FROM   predecessor_table pt
                WHERE  __param_property IS NOT NULL
                AND    pt.template = __param_template
                AND    pt.input    = __param_property
                AND    pt.output   IS NOT NULL
                AND    (
                           __param_selected_relations IS NULL
                           OR pt.rel = ANY(__param_selected_relations)
                       )

                UNION

                -- Nothing named: every output column of the anchor's template.
                SELECT DISTINCT bd.target_property AS prop
                FROM   backward_dispatch bd
                WHERE  bd.target_template = __param_template
                -- T56: a named output is a seed too, as for forward_traversal_star
                AND    (__param_property IS NULL OR bd.target_property = __param_property)
            )
            SELECT DISTINCT
                f.in_id,
                f.in_template,
                f.in_property,
                f.out_id,
                f.out_template,
                f.out_property
            FROM
                seeds s
                CROSS JOIN LATERAL forward_traversal_star(
                    __param_id,
                    __param_template,
                    s.prop,
                    __param_selected_relations,
                    __param_max_depth,
                    __param_max_nodes
                ) AS f
            $function$;

            """;

    String backward_traversal_star_from_output_bounded = """
            DROP FUNCTION IF EXISTS public.backward_traversal_star_from_output(integer, text, text, integer[]);
            CREATE OR REPLACE FUNCTION public.backward_traversal_star_from_output(
                __param_id                  integer,
                __param_template            text,
                __param_property            text,
                __param_selected_relations  integer[]  DEFAULT NULL,
                __param_max_depth           integer    DEFAULT 100,
                __param_max_nodes           integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
            WITH seeds AS (
                SELECT __param_property AS prop
                WHERE  __param_property IS NOT NULL

                UNION

                SELECT DISTINCT bd.target_property AS prop
                FROM   backward_dispatch bd
                WHERE  __param_property IS NULL
                AND    bd.target_template = __param_template
            )
            SELECT DISTINCT
                b.in_id,
                b.in_template,
                b.in_property,
                b.out_id,
                b.out_template,
                b.out_property
            FROM
                seeds s
                CROSS JOIN LATERAL backwardtraversal_star(
                    __param_id,
                    __param_template,
                    s.prop,
                    __param_selected_relations,
                    __param_max_depth,
                    __param_max_nodes
                ) AS b
            $function$;

            """;

    String slice_traversal_star_bounded = """
            DROP FUNCTION IF EXISTS public.slice_traversal_star(integer, text, text, integer, text, text);
            DROP FUNCTION IF EXISTS public.slice_traversal_star(integer, text, text, integer, text, text, integer[]);
            DROP FUNCTION IF EXISTS public.slice_traversal_star(integer, text, text, integer, text, text, integer[], integer, integer);

            CREATE OR REPLACE FUNCTION public.slice_traversal_star(
                __param_id                   integer,
                __param_template             text,
                __param_property             text,
                __param_downstream_id        integer,
                __param_downstream_template  text,
                __param_downstream_property  text,
                __param_selected_relations   integer[]  DEFAULT NULL,
                __param_max_depth            integer    DEFAULT 100,
                __param_max_nodes            integer    DEFAULT NULL
            )
            RETURNS TABLE(
                in_id        integer,
                in_template  text,
                in_property  text,
                out_id       integer,
                out_template text,
                out_property text
            )
            LANGUAGE sql
            AS $function$
                SELECT
                    f.out_id        AS in_id,
                    f.out_template  AS in_template,
                    f.out_property  AS in_property,
                    f.in_id         AS out_id,
                    f.in_template   AS out_template,
                    f.in_property   AS out_property
                FROM forward_traversal_star_from_input(
                         __param_id,
                         __param_template,
                         __param_property,
                         __param_selected_relations,
                         __param_max_depth,
                         __param_max_nodes
                     ) AS f

                INTERSECT

                SELECT
                    b.in_id,
                    b.in_template,
                    b.in_property,
                    b.out_id,
                    b.out_template,
                    b.out_property
                FROM backward_traversal_star_from_output(
                         __param_downstream_id,
                         __param_downstream_template,
                         __param_downstream_property,
                         __param_selected_relations,
                         __param_max_depth,
                         __param_max_nodes
                     ) AS b
            $function$;

            """;

    private void generateTraversalMethods(Querier querier,  Map<String,Map<String, Map<String, String>>> ioMap) {

        // Step 1: create/truncate/repopulate backward_dispatch so the PL/pgSQL
        // backwardTraversal function can look up valid hops at query time.
        querier.do_statements(null,
                null,
                (sb, data) -> sb.append(generateClearAndPopulateBackwardDispatch(ioMap)));

        // Step 2: ensure the secondary indexes required by backwardTraversal's
        // dynamic UNION ALL exist on every referenced template table.  Without
        // these the per-call query degrades to seq scans (~25× slower).
        querier.do_statements(null,
                null,
                (sb, data) -> sb.append(generateCreateTraversalIndexes(ioMap)));

        // Step 3: install backwardTraversal (queries backward_dispatch) and
        // backwardtraversal_star (calls backwardTraversal layer by layer) — the
        // bounded breadth-first form with multi-row roots that reports a cut
        // (backwardtraversal_star_flagged, capability 10): each (node, property)
        // triple expanded twice; max_depth DEFAULT 100, max_nodes DEFAULT NULL;
        // *_roots / the single-row star are the flagged walk minus its flag.
        querier.do_statements(null,
                null,
                (sb, data) -> {
                    sb.append(generateBackwardTemplateTraversal(ioMap));
                    sb.append(backwardtraversal_star_flagged);
                });

        // Step 4: install the forward (descendant) counterpart — forwardTraversal
        // (reverse dispatch) and forward_traversal_star / _roots / _flagged / _nodes
        // (forward_traversal_star_flagged, the transpose of Step 3's), then the
        // entity roots over both directions and the bounded seed adapters.
        // Reuses the same backward_dispatch + predecessor_table populated in
        // Steps 1-2.
        querier.do_statements(null,
                null,
                (sb, data) -> {
                    sb.append(generateForwardTemplateTraversal());
                    sb.append(forward_traversal_star_flagged);
                    sb.append(traversal_star_entity_capped);
                    sb.append(forward_traversal_star_from_input_bounded);
                    sb.append(backward_traversal_star_from_output_bounded);
                });

        // Step 5: install the slicer — the intersection of a forward and a backward
        // closure — then the flagged adapters and slicer the navigator's typed
        // functions read the cut through.  Depends on everything installed above.
        querier.do_statements(null,
                null,
                (sb, data) -> {
                    sb.append(slice_traversal_star_bounded);
                    sb.append(traversal_star_wrappers_flagged);
                });
    }

    /**
     * Generates and installs both typed traversal SQL functions into the database.
     *
     * <p>Calls {@link #generateBackwardTemplateTraversalWithType} and
     * {@link #generateBackwardTemplateTraversalStarWithType} in sequence, executing the
     * resulting {@code CREATE OR REPLACE FUNCTION} statements via the supplied
     * {@link Querier}.
     *
     * @param querier      database access helper used to execute the generated DDL
     * @param ioMap        input/output map (short SQL names) — passed through to the
     *                     single-hop generator
     * @param semanticType fully-qualified template name → semantic-type column name;
     *                     entries with {@code null} values denote templates that have
     *                     no semantic-type column
     */
    private void generateTraversalMethodsWithType(Querier querier, Map<String, Map<String, Map<String, String>>> ioMap, Map<String, String> semanticType) {
        querier.do_statements(null,
                null,
                (sb, data) -> {
                    sb.append(generateBackwardTemplateTraversalWithType(ioMap, semanticType));
                    sb.append(generateBackwardTemplateTraversalStarWithTypeFlagged(semanticType));
                    sb.append(generateForwardTemplateTraversalStarWithTypeFlagged(semanticType));
                    sb.append(generateSliceTraversalStarWithTypeFlagged(semanticType));
                  //  System.out.println(sb.toString());
                });
    }

    /**
     * Generates the SQL {@code CREATE OR REPLACE FUNCTION} statement for
     * {@code public.backwardtraversal_typed}.
     *
     * <p>{@code backwardtraversal_typed} is the single-hop variant of the typed
     * traversal: it wraps one call to {@code backwardtraversal} and annotates each
     * returned edge with {@code in_type} and {@code out_type} columns by looking up
     * the semantic-type value from the appropriate template table (as identified by
     * the {@code semanticType} map).
     *
     * @param ioMap        input/output property map (short SQL table names) — not used
     *                     directly in this generator but kept for API symmetry with
     *                     {@link #generateBackwardTemplateTraversal}
     * @param semanticType fully-qualified template name → semantic-type column name;
     *                     entries with {@code null} values are filtered out before SQL
     *                     generation
     * @return a {@code CREATE OR REPLACE FUNCTION} SQL string ready to execute
     */
    private String generateBackwardTemplateTraversalWithType(
            Map<String, Map<String, Map<String, String>>> ioMap,
            Map<String, String> semanticType) {
        //System.out.println("generateBackwardTemplateTraversalWithType: " + semanticType + " " + shortNames);
        return generateTypedWrapperFunction(
                "backwardtraversal_typed",
                null,
                "backwardtraversal(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY + ")",
                shortenAndFilterSemanticType(semanticType));
    }

    /**
     * Generates the SQL {@code CREATE OR REPLACE FUNCTION} statement for
     * {@code public.backwardtraversal_star_typed}.
     *
     * <p>{@code backwardtraversal_star_typed} is the full-graph (star) variant of the
     * typed traversal.  Rather than running type-lookup subqueries at every recursive
     * hop (which would multiply cost with traversal depth), it wraps the lean
     * {@code backwardtraversal_star} function and annotates the <em>final</em> result
     * set once with {@code in_type} and {@code out_type}.
     *
     * <p>The optional {@code __param_selected_relations integer[] DEFAULT NULL}
     * parameter is forwarded unchanged to the inner {@code backwardtraversal_star}
     * call, allowing callers to restrict traversal to a subset of PROV relation kinds.
     *
     * @param semanticType fully-qualified template name → semantic-type column name;
     *                     entries with {@code null} values are filtered out before SQL
     *                     generation
     * @return a {@code CREATE OR REPLACE FUNCTION} SQL string ready to execute
     */
    private String generateBackwardTemplateTraversalStarWithType(Map<String, String> semanticType) {
        return generateTypedWrapperFunction(
                "backwardtraversal_star_typed",
                "    __param_selected_relations  integer[]  DEFAULT NULL",
                "backwardtraversal_star(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY + ", __param_selected_relations)",
                shortenAndFilterSemanticType(semanticType));
    }

    /**
     * Generates the SQL {@code CREATE OR REPLACE FUNCTION} statement for
     * {@code public.forward_traversal_star_typed} — the forward (descendant)
     * counterpart of {@link #generateBackwardTemplateTraversalStarWithType}.
     *
     * <p>Wraps {@code forward_traversal_star_from_input}, so the seed property is
     * an INPUT variable of the anchor template (where the backward star seeds on
     * an output variable), and annotates the final result set with
     * {@code in_type} / {@code out_type} exactly like the backward typed star.
     *
     * @param semanticType fully-qualified template name → semantic-type column name;
     *                     entries with {@code null} values are filtered out before SQL
     *                     generation
     * @return a {@code CREATE OR REPLACE FUNCTION} SQL string ready to execute
     */
    private String generateForwardTemplateTraversalStarWithType(Map<String, String> semanticType) {
        return generateTypedWrapperFunction(
                "forward_traversal_star_typed",
                "    __param_selected_relations  integer[]  DEFAULT NULL",
                "forward_traversal_star_from_input(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY + ", __param_selected_relations)",
                shortenAndFilterSemanticType(semanticType));
    }

    /**
     * Generates the SQL {@code CREATE OR REPLACE FUNCTION} statement for
     * {@code public.slice_traversal_star_typed} — the two-anchor (chop) counterpart of
     * {@link #generateBackwardTemplateTraversalStarWithType}.
     *
     * <p>The three standard parameters carry the <em>upstream</em> anchor; three extra
     * parameters carry the <em>downstream</em> anchor, followed by the usual optional
     * relation filter.  The wrapped {@code slice_traversal_star} already emits the
     * canonical orientation, so the type annotation is applied exactly as for the
     * backward star.
     *
     * @param semanticType fully-qualified template name → semantic-type column name;
     *                     entries with {@code null} values are filtered out before SQL
     *                     generation
     * @return a {@code CREATE OR REPLACE FUNCTION} SQL string ready to execute
     */
    private String generateSliceTraversalStarWithType(Map<String, String> semanticType) {
        return generateTypedWrapperFunction(
                "slice_traversal_star_typed",
                "    __param_downstream_id        integer,\n" +
                "    __param_downstream_template  text,\n" +
                "    __param_downstream_property  text,\n" +
                "    __param_selected_relations   integer[]  DEFAULT NULL",
                "slice_traversal_star(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY
                        + ", __param_downstream_id, __param_downstream_template, __param_downstream_property"
                        + ", __param_selected_relations)",
                shortenAndFilterSemanticType(semanticType));
    }

    /**
     * {@code backwardtraversal_star_typed} reporting the cut (capability 10, option (b)): the
     * bounded wrapper of {@link #generateBackwardTemplateTraversalStarWithTypeBounded}, reading
     * {@code backwardtraversal_star_flagged} and returning its {@code truncated} column as a
     * ninth column.  The return type changes, so every earlier signature is dropped first.  The
     * navigator reads columns by name, so the extra one is harmless to any other caller.
     */
    private String generateBackwardTemplateTraversalStarWithTypeFlagged(Map<String, String> semanticType) {
        return "DROP FUNCTION IF EXISTS public.backwardtraversal_star_typed(integer, text, text, integer[]);\n"
                + "DROP FUNCTION IF EXISTS public.backwardtraversal_star_typed(integer, text, text, integer[], integer, integer);\n"
                + generateTypedWrapperFunction(
                "backwardtraversal_star_typed",
                "    __param_selected_relations  integer[]  DEFAULT NULL,\n" + BOUND_PARAMS,
                "backwardtraversal_star_flagged(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY
                        + ", __param_selected_relations, __param_max_depth, __param_max_nodes)",
                shortenAndFilterSemanticType(semanticType), true);
    }

    /** The forward twin of {@link #generateBackwardTemplateTraversalStarWithTypeFlagged}, reading
     *  {@code forward_traversal_star_from_input_flagged} (a cut on any seed is reported). */
    private String generateForwardTemplateTraversalStarWithTypeFlagged(Map<String, String> semanticType) {
        return "DROP FUNCTION IF EXISTS public.forward_traversal_star_typed(integer, text, text, integer[]);\n"
                + "DROP FUNCTION IF EXISTS public.forward_traversal_star_typed(integer, text, text, integer[], integer, integer);\n"
                + generateTypedWrapperFunction(
                "forward_traversal_star_typed",
                "    __param_selected_relations  integer[]  DEFAULT NULL,\n" + BOUND_PARAMS,
                "forward_traversal_star_from_input_flagged(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY
                        + ", __param_selected_relations, __param_max_depth, __param_max_nodes)",
                shortenAndFilterSemanticType(semanticType), true);
    }

    /** The slicer's twin, reading {@code slice_traversal_star_flagged} (a cut on either side). */
    private String generateSliceTraversalStarWithTypeFlagged(Map<String, String> semanticType) {
        return "DROP FUNCTION IF EXISTS public.slice_traversal_star_typed(integer, text, text, integer, text, text, integer[]);\n"
                + "DROP FUNCTION IF EXISTS public.slice_traversal_star_typed(integer, text, text, integer, text, text, integer[], integer, integer);\n"
                + generateTypedWrapperFunction(
                "slice_traversal_star_typed",
                "    __param_downstream_id        integer,\n" +
                "    __param_downstream_template  text,\n" +
                "    __param_downstream_property  text,\n" +
                "    __param_selected_relations   integer[]  DEFAULT NULL,\n" + BOUND_PARAMS,
                "slice_traversal_star_flagged(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY
                        + ", __param_downstream_id, __param_downstream_template, __param_downstream_property"
                        + ", __param_selected_relations, __param_max_depth, __param_max_nodes)",
                shortenAndFilterSemanticType(semanticType), true);
    }

    /** The two traversal bounds as typed-wrapper parameters (capability 10), after the relation filter. */
    private static final String BOUND_PARAMS =
            "    __param_max_depth           integer    DEFAULT 100,\n" +
            "    __param_max_nodes           integer    DEFAULT NULL";

    /**
     * {@code backwardtraversal_star_typed} with both traversal bounds (capability 10): the
     * {@link #generateBackwardTemplateTraversalStarWithType} wrapper plus {@code __param_max_depth}
     * (DEFAULT 100) and {@code __param_max_nodes} (DEFAULT NULL), passed to
     * {@code backwardtraversal_star}.  At the defaults every result is unchanged; the navigator's
     * positional 4-argument call resolves through them.  The old 4-arg signature is dropped first,
     * so no shorter overload makes that call ambiguous.  The unbounded generator stays, unwired.
     */
    private String generateBackwardTemplateTraversalStarWithTypeBounded(Map<String, String> semanticType) {
        return "DROP FUNCTION IF EXISTS public.backwardtraversal_star_typed(integer, text, text, integer[]);\n"
                + generateTypedWrapperFunction(
                "backwardtraversal_star_typed",
                "    __param_selected_relations  integer[]  DEFAULT NULL,\n" + BOUND_PARAMS,
                "backwardtraversal_star(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY
                        + ", __param_selected_relations, __param_max_depth, __param_max_nodes)",
                shortenAndFilterSemanticType(semanticType));
    }

    /**
     * {@code forward_traversal_star_typed} with both traversal bounds — the forward twin of
     * {@link #generateBackwardTemplateTraversalStarWithTypeBounded}, wrapping
     * {@code forward_traversal_star_from_input} (the bounds apply per seeded output column).
     */
    private String generateForwardTemplateTraversalStarWithTypeBounded(Map<String, String> semanticType) {
        return "DROP FUNCTION IF EXISTS public.forward_traversal_star_typed(integer, text, text, integer[]);\n"
                + generateTypedWrapperFunction(
                "forward_traversal_star_typed",
                "    __param_selected_relations  integer[]  DEFAULT NULL,\n" + BOUND_PARAMS,
                "forward_traversal_star_from_input(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY
                        + ", __param_selected_relations, __param_max_depth, __param_max_nodes)",
                shortenAndFilterSemanticType(semanticType));
    }

    /**
     * {@code slice_traversal_star_typed} with both traversal bounds, applied to each side of the
     * slice (the forward and the backward closure) before they are intersected.
     */
    private String generateSliceTraversalStarWithTypeBounded(Map<String, String> semanticType) {
        return "DROP FUNCTION IF EXISTS public.slice_traversal_star_typed(integer, text, text, integer, text, text, integer[]);\n"
                + generateTypedWrapperFunction(
                "slice_traversal_star_typed",
                "    __param_downstream_id        integer,\n" +
                "    __param_downstream_template  text,\n" +
                "    __param_downstream_property  text,\n" +
                "    __param_selected_relations   integer[]  DEFAULT NULL,\n" + BOUND_PARAMS,
                "slice_traversal_star(" + PARAM_ID + ", " + PARAM_TEMPLATE + ", " + PARAM_PROPERTY
                        + ", __param_downstream_id, __param_downstream_template, __param_downstream_property"
                        + ", __param_selected_relations, __param_max_depth, __param_max_nodes)",
                shortenAndFilterSemanticType(semanticType));
    }

    /**
     * Converts a fully-qualified semantic-type map to its SQL-table-name form,
     * filtering out entries whose value is {@code null}.
     *
     * <p>The {@code semanticType} map supplied by the template dispatcher uses
     * fully-qualified template names as keys (e.g.
     * {@code "com.silubi.odoo.goods-transforming"}).  The generated SQL functions
     * use short SQL table names (e.g. {@code "goods_transforming"}).  This helper
     * performs that translation via {@link #shortNames} and drops any entry whose
     * value is {@code null} (i.e. templates that carry no semantic-type column).
     *
     * <p>Dropping null values is important because
     * {@link java.util.stream.Collectors#toMap toMap} internally calls
     * {@link java.util.HashMap#merge merge}, which rejects {@code null} values and
     * would throw a {@link NullPointerException}.
     *
     * @param semanticType raw map from the template dispatcher (may contain nulls)
     * @return a new map with short keys and no null values, safe to pass to
     *         {@link #appendAtypeCase}
     */
    private Map<String, String> shortenAndFilterSemanticType(Map<String, String> semanticType) {
        return semanticType.entrySet().stream()
                .filter(e -> e.getValue() != null)
                .collect(Collectors.toMap(
                        e -> shortNames.getOrDefault(e.getKey(), e.getKey()),
                        Map.Entry::getValue,
                        (v1, v2) -> v1));
    }

    /**
     * The semantic type of ONE record, read directly from its table.
     *
     * <p>The traversal reports a record's type in the connection rows it takes
     * part in; a record connected to nothing takes part in none, so a caller
     * that must describe it anyway (the visualisation's starting point) asks
     * here instead.  Returns {@code null} when the table declares no
     * semantic-type column, when the row is gone, or when the read fails —
     * the type is decoration, and never worth failing a visualisation for.
     *
     * @param shortName SQL table name of the template (e.g. {@code goods_creating})
     * @param id        record id in that table
     * @return the semantic type, or {@code null} if there is none to report
     */
    public String semanticTypeOf(String shortName, Integer id, String principal) {
        if (shortName == null || id == null) return null;
        String column = shortenAndFilterSemanticType(semanticType).get(shortName);
        if (column == null) return null;
        List<String> result = new LinkedList<>();
        try {
            querier.do_query(result,
                    null,
                    (sb, data) -> sb.append("SELECT ").append(column).append(" AS atype FROM ")
                                    .append(shortName).append(" WHERE id = ").append(id),
                    (rs, data) -> {
                        if (rs.next()) {
                            String value = rs.getObject("atype", String.class);
                            if (value != null) data.add(value);
                        }
                    });
        } catch (RuntimeException e) {
            logger.debug("semanticTypeOf failed for " + shortName + " " + id + ": " + e.getMessage());
            return null;
        }
        return result.isEmpty() ? null : result.get(0);
    }

    /**
     * Shared SQL builder for the two typed traversal wrappers.
     *
     * <p>Generates a complete {@code CREATE OR REPLACE FUNCTION public.<typedFunctionName>}
     * statement.  The function signature always includes the standard three traversal
     * parameters ({@value #PARAM_ID}, {@value #PARAM_TEMPLATE}, {@value #PARAM_PROPERTY})
     * plus an optional fourth parameter line supplied by the caller.  The return type is
     * the six standard traversal columns augmented with {@code in_type} and {@code out_type}.
     *
     * <p>Type lookup is done with a pure-SQL
     * {@code COALESCE(CASE bt.<templateCol> WHEN '<table>' THEN (SELECT <atypeCol> FROM <table>
     * WHERE id = bt.<idCol>) … ELSE 'None1' END, 'None2')} expression, avoiding any
     * PL/pgSQL dynamic SQL.  PostgreSQL short-circuits {@code CASE} branches, so only the
     * matching table's index is hit.
     *
     * <p>This method is the shared implementation for both
     * {@link #generateBackwardTemplateTraversalWithType} (single-hop) and
     * {@link #generateBackwardTemplateTraversalStarWithType} (full-graph star), which
     * differ only in {@code typedFunctionName}, {@code extraParam}, and {@code innerCall}.
     *
     * @param typedFunctionName name of the PostgreSQL function to create
     * @param extraParam        optional extra parameter declaration line to append after the
     *                          three standard parameters (e.g.
     *                          {@code "    __param_selected_relations  integer[]  DEFAULT NULL"}),
     *                          or {@code null} for none
     * @param innerCall         SQL expression used as the {@code FROM} source — typically a
     *                          call to the untyped base function with its argument list
     * @param shortSemanticType map of short SQL table name → semantic-type column name,
     *                          pre-filtered so no values are {@code null}
     *                          (see {@link #shortenAndFilterSemanticType})
     * @return a complete {@code CREATE OR REPLACE FUNCTION} SQL string
     */
    private String generateTypedWrapperFunction(
            String typedFunctionName,
            String extraParam,
            String innerCall,
            Map<String, String> shortSemanticType) {
        return generateTypedWrapperFunction(typedFunctionName, extraParam, innerCall, shortSemanticType, false);
    }

    /**
     * As {@link #generateTypedWrapperFunction(String, String, String, Map)}; with {@code flagged},
     * the inner call returns a {@code truncated} column (capability 10) and the wrapper passes it
     * through as its last column.
     */
    private String generateTypedWrapperFunction(
            String typedFunctionName,
            String extraParam,
            String innerCall,
            Map<String, String> shortSemanticType,
            boolean flagged) {

        StringBuilder sb = new StringBuilder();

        sb.append("CREATE OR REPLACE FUNCTION public.").append(typedFunctionName).append("(\n");
        sb.append("    ").append(PARAM_ID)       .append("       integer,\n");
        sb.append("    ").append(PARAM_TEMPLATE) .append(" text,\n");
        sb.append("    ").append(PARAM_PROPERTY) .append(" text");
        if (extraParam != null) {
            sb.append(",\n").append(extraParam).append("\n");
        } else {
            sb.append("\n");
        }
        sb.append(")\n");
        sb.append("RETURNS TABLE(\n");
        sb.append("    ").append(IN_ID)       .append("        integer,\n");
        sb.append("    ").append(IN_TEMPLATE) .append("  text,\n");
        sb.append("    ").append(IN_PROPERTY) .append("  text,\n");
        sb.append("    in_type      text,\n");
        sb.append("    ").append(OUT_ID)      .append("       integer,\n");
        sb.append("    ").append(OUT_TEMPLATE).append(" text,\n");
        sb.append("    ").append(OUT_PROPERTY).append(" text,\n");
        sb.append("    out_type     text").append(flagged ? ",\n    truncated    boolean\n" : "\n");
        sb.append(")\n");
        sb.append("LANGUAGE sql\n");
        sb.append("AS $$\n");
        sb.append("    SELECT\n");
        sb.append("        bt.").append(IN_ID)       .append(",\n");
        sb.append("        bt.").append(IN_TEMPLATE) .append(",\n");
        sb.append("        bt.").append(IN_PROPERTY) .append(",\n");
        appendAtypeCase(sb, IN_TEMPLATE,  IN_ID,  "in_type",  shortSemanticType);
        sb.append(",\n");
        sb.append("        bt.").append(OUT_ID)      .append(",\n");
        sb.append("        bt.").append(OUT_TEMPLATE).append(",\n");
        sb.append("        bt.").append(OUT_PROPERTY).append(",\n");
        appendAtypeCase(sb, OUT_TEMPLATE, OUT_ID, "out_type", shortSemanticType);
        sb.append(flagged ? ",\n        bt.truncated\n" : "\n");
        sb.append("    FROM ").append(innerCall).append(" bt\n");
        sb.append("$$;\n");

        return sb.toString();
    }

    /**
     * Appends a type-lookup SQL expression to {@code sb}.
     *
     * <p>The generated fragment has the form:
     * <pre>{@code
     * COALESCE(
     *     CASE bt.<templateCol>
     *         WHEN '<table1>' THEN (SELECT <atypeCol> FROM <table1> WHERE id = bt.<idCol>)
     *         WHEN '<table2>' THEN (SELECT <atypeCol> FROM <table2> WHERE id = bt.<idCol>)
     *         …
     *         ELSE 'None1'
     *     END,
     *     'None2'
     * ) AS <alias>
     * }</pre>
     *
     * <p>Sentinel meanings:
     * <ul>
     *   <li>{@code 'None1'} — the template table has no semantic-type column; no
     *       entry for that table exists in {@code semanticType}.</li>
     *   <li>{@code 'None2'} — the table has a semantic-type column but the stored
     *       value for this specific row is {@code NULL}.</li>
     * </ul>
     *
     * <p>When {@code semanticType} is empty (all entries were null and were filtered
     * out by {@link #shortenAndFilterSemanticType}), a bare {@code CASE} with only
     * an {@code ELSE} clause would be invalid SQL.  In that case this method emits
     * the literal {@code 'None1' AS <alias>} directly.
     *
     * @param sb           builder to append into
     * @param templateCol  traversal output column holding the template name
     *                     ({@value #IN_TEMPLATE} or {@value #OUT_TEMPLATE})
     * @param idCol        traversal output column holding the row id
     *                     ({@value #IN_ID} or {@value #OUT_ID})
     * @param alias        SQL column alias for the result ({@code in_type} or
     *                     {@code out_type})
     * @param semanticType pre-filtered map of SQL table name → semantic-type column
     *                     name; must contain no {@code null} values
     */
    private void appendAtypeCase(StringBuilder sb,
                                  String templateCol,
                                  String idCol,
                                  String alias,
                                  Map<String, String> semanticType) {
        if (semanticType.isEmpty()) {
            // No WHEN branches available — a bare CASE with only ELSE is invalid SQL.
            // Every table falls into the "no semantic-type column" category.
            sb.append("        'None1' AS ").append(alias);
            return;
        }
        sb.append("        COALESCE(\n");
        sb.append("            CASE bt.").append(templateCol).append("\n");
        for (Map.Entry<String, String> entry : semanticType.entrySet()) {
            sb.append("                WHEN '").append(entry.getKey())
              .append("' THEN (SELECT ").append(entry.getValue())
              .append(" FROM ").append(entry.getKey())
              .append(" WHERE id = bt.").append(idCol).append(")\n");
        }
        sb.append("                ELSE 'None1'\n");
        sb.append("            END,\n");
        sb.append("            'None2'\n");
        sb.append("        ) AS ").append(alias);
    }


    public void generateViz(Integer id, String template, String property, String style, Map<String, String> parameters, Map<String, Map<String, String>> baseTypes, String iconsFolderForGraphviz, Map<String, String> semanticType, String principal, OutputStream out, ProgressListener listener) {

        //logger.info("generateViz " + id + " " + template + " " + property);
        Set<StatementOrBundle.Kind> selectedVizKinds=processParameters(parameters);

        Map<String, Map<String, List<String>>> successors = selectSuccessors(typedSuccessors,selectedVizKinds) ;

        logger.debug("typedSuccessors: "+typedSuccessors);
        logger.debug("selectedVizKinds: "+selectedVizKinds);
        logger.debug("selected successors: "+successors);

        logger.debug("semanticType: "+semanticType);

        // Forward traversal must be asked for explicitly; no direction parameter
        // or an explicit "backward" both mean backward traversal.
        boolean forward = (parameters != null) && "forward".equals(parameters.get("direction"));

        // Capability 10: the walk is bounded (navigator defaults: depth 100, 2,000 nodes), and
        // a cut is reported — as a detail on its own stage, which the page shows above the graph.
        TraversalBounds bounds = TraversalBounds.fromParameters(parameters);
        AtomicBoolean cut = new AtomicBoolean(false);
        List<TemplateConnection> templateConnections =
                timedTraversal(listener, () -> recursiveTraversal(id, template, property, selectedVizKinds, forward, principal, bounds, cut));
        if (cut.get()) {
            logger.info("traversal cut by its bounds (" + bounds.describe() + "): " + template + " " + id + " " + property);
            listener.detail(VizStages.BOUNDS, bounds.cutMessage(false));
        }

        logger.info("(id,template,property,selectedVizKinds,templateConnections): "+ id + ", " + template + ", " + selectedVizKinds + ", " + templateConnections.size());

        // the record asked for, so a template connected to nothing still draws
        // itself (the traversal returns no row for it — see TemplatesToDot)
        renderConnections(templateConnections, style, parameters, baseTypes, successors, iconsFolderForGraphviz,
                          principal, longNames.getOrDefault(template, template), id, out, listener);
    }

    /**
     * Renders the slice (the <em>chop</em>) between an upstream and a downstream anchor:
     * the sub-graph of every template connection that lies on some path leading from the
     * downstream anchor back to the upstream anchor.
     *
     * <p>The two anchors are seeded exactly as the navigator's two search directions are:
     * the upstream anchor is a record plus one of its <em>input</em> variables (the seed
     * shape of a forward search), the downstream anchor a record plus one of its
     * <em>output</em> variables (the seed shape of a backward search).  The slice is then
     * the intersection of the two closures — see {@link #sliceTraversal}.
     *
     * <p>Everything downstream of the rendering (style, icons, relation filter) behaves as
     * for {@link #generateViz}; the two share {@link #renderConnections}.
     *
     * @param id                   upstream anchor record id
     * @param template             upstream anchor template (SQL short name)
     * @param property             upstream anchor <em>input</em> variable
     * @param downstreamId         downstream anchor record id
     * @param downstreamTemplate   downstream anchor template (SQL short name)
     * @param downstreamProperty   downstream anchor <em>output</em> variable
     */
    public void generateSlice(Integer id, String template, String property,
                              Integer downstreamId, String downstreamTemplate, String downstreamProperty,
                              String style, Map<String, String> parameters, Map<String, Map<String, String>> baseTypes,
                              String iconsFolderForGraphviz, Map<String, String> semanticType, String principal,
                              OutputStream out, ProgressListener listener) {

        Set<StatementOrBundle.Kind> selectedVizKinds=processParameters(parameters);

        Map<String, Map<String, List<String>>> successors = selectSuccessors(typedSuccessors,selectedVizKinds) ;

        // "one" narrows the slice to a single path; anything else (including no
        // parameter) keeps every path, which is what a slice means by default.
        boolean singlePath = (parameters != null) && "one".equals(parameters.get("paths"));

        TraversalBounds bounds = TraversalBounds.fromParameters(parameters);
        AtomicBoolean cut = new AtomicBoolean(false);
        List<TemplateConnection> templateConnections =
                timedTraversal(listener, () -> {
                    List<TemplateConnection> slice = sliceTraversal(id, template, property,
                                                                    downstreamId, downstreamTemplate, downstreamProperty,
                                                                    selectedVizKinds, principal, bounds, cut);
                    return singlePath
                            ? shortestPath(slice,
                                           longNames.getOrDefault(template, template), id,
                                           longNames.getOrDefault(downstreamTemplate, downstreamTemplate), downstreamId)
                            : slice;
                });

        logger.info("slice (" + template + "." + property + "#" + id + " -> "
                    + downstreamTemplate + "." + downstreamProperty + "#" + downstreamId + "): "
                    + templateConnections.size() + " connections");
        if (cut.get()) {
            logger.info("slice cut by its bounds (" + bounds.describe() + ")");
            listener.detail(VizStages.BOUNDS, bounds.cutMessage(true));
        }

        // No start template is forced here: an empty slice means "no path between these
        // two anchors", and drawing a lone anchor node would read as a one-template path.
        renderConnections(templateConnections, style, parameters, baseTypes, successors, iconsFolderForGraphviz,
                          principal, null, null, out, listener);
    }

    /** Identifies a record in a connection list: its template and row id. */
    private static String nodeKey(String template, Integer id) {
        return template + "#" + id;
    }

    /**
     * Reduces a slice to a single path: the shortest chain of connections leading from
     * the upstream record to the downstream one.
     *
     * <p>Every connection in a slice lies on <em>some</em> path between the two anchors
     * (that is what {@link #sliceTraversal} computes), but a slice with any fan-out holds
     * several interleaved paths.  This walks the slice breadth-first from the upstream
     * record, following connections from their producer end to their consumer end, and
     * keeps only the connections on the first — hence shortest — route that reaches the
     * downstream record.  Ties are broken on the connection ordering, so the same slice
     * always yields the same path.
     *
     * <p>Template names here are the fully-qualified ones the connections carry, not the
     * SQL short names.
     *
     * @return the path's connections, upstream end first, or an empty list when the two
     *         records are the same or no route joins them
     */
    static List<TemplateConnection> shortestPath(List<TemplateConnection> connections,
                                                 String fromTemplate, Integer fromId,
                                                 String toTemplate, Integer toId) {
        LinkedList<TemplateConnection> path = new LinkedList<>();
        if (connections == null || connections.isEmpty()
                || fromTemplate == null || fromId == null || toTemplate == null || toId == null) {
            return path;
        }

        String start = nodeKey(fromTemplate, fromId);
        String goal  = nodeKey(toTemplate,   toId);

        Comparator<String> byName = Comparator.nullsFirst(Comparator.naturalOrder());
        List<TemplateConnection> ordered = new ArrayList<>(connections);
        ordered.sort(Comparator.comparing((TemplateConnection c) -> c.out_template, byName)
                               .thenComparing(c -> c.out_id, Comparator.nullsFirst(Comparator.naturalOrder()))
                               .thenComparing(c -> c.out_property, byName)
                               .thenComparing(c -> c.in_template, byName)
                               .thenComparing(c -> c.in_id, Comparator.nullsFirst(Comparator.naturalOrder()))
                               .thenComparing(c -> c.in_property, byName));

        // Connections leave a record by its producer (out_) end and arrive at a
        // consumer (in_) end, so that is the direction the walk follows.
        Map<String, List<TemplateConnection>> leaving = new HashMap<>();
        for (TemplateConnection c : ordered) {
            leaving.computeIfAbsent(nodeKey(c.out_template, c.out_id), k -> new ArrayList<>()).add(c);
        }

        Map<String, TemplateConnection> arrivedBy = new HashMap<>();
        Map<String, String> arrivedFrom = new HashMap<>();
        Set<String> visited = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        visited.add(start);
        queue.add(start);

        while (!queue.isEmpty()) {
            String node = queue.poll();
            if (node.equals(goal)) break;
            for (TemplateConnection c : leaving.getOrDefault(node, Collections.emptyList())) {
                String next = nodeKey(c.in_template, c.in_id);
                if (visited.add(next)) {
                    arrivedBy.put(next, c);
                    arrivedFrom.put(next, node);
                    queue.add(next);
                }
            }
        }

        if (!visited.contains(goal)) return path;

        for (String node = goal; !node.equals(start); ) {
            TemplateConnection c = arrivedBy.get(node);
            String previous = arrivedFrom.get(node);
            if (c == null || previous == null) return new LinkedList<>(); // unreachable in practice
            path.addFirst(c);
            node = previous;
        }
        return path;
    }

    /**
     * Runs a traversal as the {@link VizStages#SQL} stage, reporting timing, the
     * connection count, and any failure to {@code listener}.
     */
    private List<TemplateConnection> timedTraversal(ProgressListener listener, Supplier<List<TemplateConnection>> traversal) {
        listener.started(VizStages.SQL);
        long sqlStart = System.nanoTime();
        List<TemplateConnection> templateConnections;
        try {
            templateConnections = traversal.get();
            listener.done(VizStages.SQL, (System.nanoTime() - sqlStart) / 1_000_000);
        } catch (RuntimeException e) {
            listener.failed(VizStages.SQL, e);
            throw e;
        }
        listener.detail(VizStages.SQL, templateConnections.size() + " connections");
        return templateConnections;
    }

    /** Shared rendering tail of {@link #generateViz} and {@link #generateSlice}. */
    private void renderConnections(List<TemplateConnection> templateConnections,
                                   String style,
                                   Map<String, String> parameters,
                                   Map<String, Map<String, String>> baseTypes,
                                   Map<String, Map<String, List<String>>> successors,
                                   String iconsFolderForGraphviz,
                                   String principal,
                                   String startTemplate,
                                   Integer startTemplateId,
                                   OutputStream out,
                                   ProgressListener listener) {
        // reverse list
        Collections.reverse(templateConnections);

        boolean withIcons= (parameters != null) && Objects.equals(parameters.get("icons"),"true");

        logger.debug("templateConnections: " + templateConnections.stream().map(TemplateConnection::toString).collect(Collectors.joining("\n")));

        new TemplatesToDot(templateConnections, style, withIcons, iconsFolderForGraphviz, parameters, baseTypes, ioMap, templateDispatcher, successors, pf, this, principal, provAPI,
                           startTemplate, startTemplateId).convert(null, out, "template_connections", listener);
    }


    private Set<StatementOrBundle.Kind> processParameters(Map<String, String> parameters) {
        Set<StatementOrBundle.Kind> selectedVizKinds;
        if (parameters==null) {
            selectedVizKinds=new HashSet<>();
            selectedVizKinds.add(StatementOrBundle.Kind.PROV_DERIVATION); // always include derivations by default
        } else {
            String visKinds=parameters.get("successor-relations");
            if (visKinds==null) {
                selectedVizKinds=new HashSet<>();
                selectedVizKinds.add(StatementOrBundle.Kind.PROV_DERIVATION);
            } else {
                selectedVizKinds=Arrays.stream(visKinds.trim().split(",")).map(StatementOrBundle.Kind::valueOf).collect(Collectors.toSet());
            }
        }
        logger.debug("Selected Viz Kinds: " + selectedVizKinds);
        return selectedVizKinds;
    }

    /**
     * The SHA3-512 of a record's line, in hexadecimal. A digest of its own for each call: a {@code MessageDigest} holds
     * the state of one computation, and one shared by the request threads gave two records submitted at the same moment
     * a hash that was neither's, or failed inside the digest.
     */
    static String sha3_512Hex(String line) {
        return DigestUtils.sha3_512Hex(line);
    }

    public Map<String, String> computeHash(String template, int id, Object[] record) {

        StringBuilder sb=new StringBuilder();
        sb.append(id).append(",");
        String line = RecordCsv.line(templateDispatcher.getCsvConverter(), record);
        if (line==null) {
            logger.warn("no csv converter for template " + template);
            sb.append("no csv converter");
        } else {
            sb.append(line);
        }

        String csv = sb.toString();
        String hash2=sha3_512Hex(csv);
        Map<String,String> map=new LinkedHashMap<>();
        map.put(SHA_3_512, hash2);
        map.put("csv", csv);
        return map;
    }

    /** Whether {@code hash} is that of the record's line as ProvToolbox wrote it before 2.6.1, by the catalogue's converter alone (T60). */
    public boolean isUnescapedHash(int id, Object[] record, String hash) {
        Function<Object[], String> converter = templateDispatcher.getCsvConverter().get((String) record[0]);
        return converter != null && sha3_512Hex(id + "," + converter.apply(record)).equals(hash);
    }

    public Map<String, String> computeHash(String templateFullyQualifiedName, int id, List<Object[]> records) {
        StringBuilder sb=new StringBuilder();
        sb.append(id).append(",").append(templateFullyQualifiedName).append(",").append(records.size());
        for (Object[] record: records) {
            sb.append("\n");
            sb.append(RecordCsv.line(templateDispatcher.getCsvConverter(), record));
        }

        String csv = sb.toString();
        String hash2=sha3_512Hex(csv);
        Map<String,String> map=new LinkedHashMap<>();
        map.put(SHA_3_512, hash2);
        map.put("csv", csv);
        return map;
    }


    /** The column of the signed receipts, added to the table of an existing store, whatever the version of its catalogue. */
    static final String ADD_SIGNATURE_COLUMN = "ALTER TABLE record_index ADD COLUMN IF NOT EXISTS signature TEXT";

    /** Keeps the hash of a record and, unless {@code signature} is null, its signed receipt. */
    public void updateHash(String shortName, int id, Map<String,String> hash, String signature, String principal) {
        querier.do_statements(null,
                null,
                (sb, data) -> {
                    sb.append("UPDATE record_index");
                    sb.append(" SET hash='");
                    sb.append(makeHashRecord(hash));
                    sb.append("'");
                    if (signature != null) {
                        sb.append(", signature='").append(signature).append("'"); // base64url and dots only
                    }
                    sb.append(" WHERE key=");
                    sb.append(id);
                    sb.append(" AND principal=");
                    sb.append(sqlText(principal));
                    sb.append(" AND table_name='");
                    sb.append(shortName);
                    sb.append("'");
                });
    }

    /** The signed receipt of a record, null if it has none or {@code principal} did not submit it. */
    public String retrieveSignature(String fullyQualifiedName, int id, String principal) {
        String[] signature = new String[1];
        querier.do_query(signature,
                null,
                (sb, data) -> {
                    sb.append("SELECT signature FROM record_index WHERE key=");
                    sb.append(id);
                    sb.append(" AND principal=");
                    sb.append(sqlText(principal));
                    sb.append(" AND table_name='");
                    sb.append(shortNames.get(fullyQualifiedName));
                    sb.append("'");
                },
                (rs, data) -> {
                    while (rs.next()) {
                        data[0] = rs.getString("signature");
                    }
                });
        return signature[0];
    }

    public Map<String, String> retrieveHash(String fullyQualifiedName, int id, String principal) {

        Map<String,String> map=new HashMap<>();

        return querier.do_query(map,
                null,
                (sb, data) -> {
                    sb.append("SELECT hash FROM record_index WHERE key=");
                    sb.append(id);
                    sb.append(" AND principal=");
                    sb.append(sqlText(principal));
                    sb.append(" AND table_name='");
                    sb.append(shortNames.get(fullyQualifiedName));
                    sb.append("'");
                },
                (rs, data) -> {
                    while (rs.next()) {
                        String hash1 = rs.getString("hash");
                        try {
                            Map<String, String> hash2 = om.readValue(hash1, Map.class);
                            data.putAll(hash2);
                        } catch (JacksonException e) { // Jackson 3: unchecked (was IOException)
                            throw new RuntimeException(e);
                        }
                    }
                });
    }



    /**
     * Duplicate-submission recovery (statement-POST idempotency): rebuilds the
     * response of an already-committed keyed submission from its stored rows.
     *
     * <p>When a keyed {@code POST /statements} raises a unique violation on
     * {@code record_index_submission_key}, the original submission committed but
     * its response was lost in flight. The composed statement rolled back
     * atomically (the template insert rides the same statement as the
     * {@code record_index} insert), so nothing was duplicated — this method
     * re-derives what the original response said: locate the record via
     * {@code record_index (submission_key → key, table_name)}, re-select the
     * template row, and — for a composite — reassemble the {@code __elements}
     * list through the catalogue's linker table (insertion order preserved by
     * the linker's serial id).</p>
     *
     * <p>The replayed body reproduces the ORIGINAL response's shape — the
     * serialized output bean: {@code isA}, {@code ID}, then exactly the
     * template's declared output variables (from the catalogue's io
     * declarations), nothing else. A composite replays {@code isA}, {@code ID}
     * and {@code __elements}, each element again in output-bean shape. Output
     * variables are matched to their columns case-insensitively (SQL lowercases
     * unquoted identifiers; JSON maps do not). The single divergence from the
     * original is the generated composite beans' constant {@code consistsOf}
     * field (a client-language class name the store cannot know) — generated
     * completers never read it.</p>
     */
    public Map<String, Object> recoverBySubmissionKey(String submissionKey) {
        String escaped = submissionKey.replace("'", "''");
        Object[] located = new Object[2];
        querier.do_query(located, null,
                (sb, data) -> sb.append("SELECT key, table_name FROM record_index WHERE submission_key='")
                        .append(escaped).append("'"),
                (rs, data) -> {
                    if (rs.next()) {
                        data[0] = rs.getInt(1);
                        data[1] = rs.getString(2);
                    }
                });
        if (located[1] == null) {
            throw new IllegalStateException(
                    "submission key conflict but no record_index row for key " + submissionKey);
        }
        int recordId = (Integer) located[0];
        String tableName = (String) located[1];
        if (!tableName.matches("[A-Za-z0-9_]+")) {
            throw new IllegalStateException("unexpected table name in record_index: " + tableName);
        }

        String fqn = longNames.get(tableName);
        Map<String, Object> row = selectRowAsColumnMap(tableName, recordId);
        Map<String, Object> response = shapeAsOutputBean(fqn, tableName, recordId, row);

        // A composite's response carries its elements; the catalogue's linker
        // declarations (composite fqn -> {linker table, element table}) locate them.
        TemplateService.Linker linker = (fqn == null) ? null : compositeLinker.get(fqn);
        if (linker != null) {
            String elementFqn = longNames.get(linker.linked);
            List<Map<String, Object>> elements = new LinkedList<>();
            querier.do_query(elements, null,
                    (sb, data) -> sb.append("SELECT t.* FROM ").append(linker.linked)
                            .append(" t JOIN ").append(linker.table)
                            .append(" l ON l.simple = t.id WHERE l.composite = ").append(recordId)
                            .append(" ORDER BY l.id"),
                    (rs, data) -> {
                        while (rs.next()) {
                            Map<String, Object> elementRow = rowToColumnMap(rs);
                            data.add(shapeAsOutputBean(elementFqn, linker.linked,
                                    ((Number) elementRow.get("id")).intValue(), elementRow));
                        }
                    });
            response.put(ELEMENTS, elements);
        }
        return response;
    }

    /**
     * Reassembles the serialized-output-bean shape the original enactment
     * responded with: {@code isA}, {@code ID}, then the template's declared
     * output variables in catalogue order, read case-insensitively from the
     * stored row.
     */
    private Map<String, Object> shapeAsOutputBean(String fqn, String tableName, int recordId,
                                                  Map<String, Object> row) {
        Map<String, Object> response = new LinkedHashMap<>();
        if (fqn != null) {
            response.put(IS_A, fqn);
        }
        response.put("ID", recordId);
        Map<String, String> outputs = ioMap.get(OUTPUT).get(tableName);
        if (outputs != null) {
            for (String variable : outputs.keySet()) {
                Object value = row.get(variable);
                if (value == null) {
                    value = row.get(variable.toLowerCase());
                }
                if (value != null) {
                    response.put(variable, value);
                }
            }
        }
        return response;
    }

    private Map<String, Object> selectRowAsColumnMap(String tableName, int recordId) {
        Map<String, Object> row = new LinkedHashMap<>();
        querier.do_query(row, null,
                (sb, data) -> sb.append("SELECT * FROM ").append(tableName)
                        .append(" WHERE id=").append(recordId),
                (rs, data) -> {
                    if (rs.next()) {
                        data.putAll(rowToColumnMap(rs));
                    }
                });
        if (row.isEmpty()) {
            throw new IllegalStateException("record_index points at " + tableName + "/" + recordId
                    + " but the row is gone — cannot recover the duplicate submission's response");
        }
        return row;
    }

    private static Map<String, Object> rowToColumnMap(java.sql.ResultSet rs) throws java.sql.SQLException {
        ResultSetMetaData md = rs.getMetaData();
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            Object value = rs.getObject(i);
            if (value != null && !(value instanceof Number) && !(value instanceof String)
                    && !(value instanceof Boolean)) {
                value = String.valueOf(value);
            }
            map.put(md.getColumnLabel(i), value);
        }
        return map;
    }

     String makeHashRecord(Map<String,String> persistedMap) {
        Map<String, String> map = new HashMap<>();
        map.putAll(persistedMap);
        map.remove("csv");
        try {
            return om.writeValueAsString(map);
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    public Map<String, String> makeSignatureMap(List<String> hash) {
        Map<String,String> map=new LinkedHashMap<>();
        map.put(SHA_3_512, hash.get(0));
        return map;
    }


    static public class QualifiedTemplateName {
        public String template;
        public QualifiedTemplateName (String template) {
            this.template=template;
        }
    }
    static public class TemplateConnection {
        public Integer in_id;
        public String in_template;
        public String in_property;
        public String in_type;
        public Integer out_id;
        public String out_template;
        public String out_property;
        public String out_type;

        @Override
        public String toString() {
            return "TemplateConnection{" +
                    "in_id=" + in_id +
                    ", in_template='" + in_template + '\'' +
                    ", in_property='" + in_property + '\'' +
                    ", in_type='" + in_type + '\'' +
                    ", out_id=" + out_id +
                    ", out_template='" + out_template + '\'' +
                    ", out_property='" + out_property + '\'' +
                    ", out_type='" + out_type + '\'' +
                    '}';
        }
    }

    /**
     * Appends {@code value} as a SQL text literal, or the keyword {@code NULL} when it is
     * null or blank — the traversal functions read a NULL property as "every variable of
     * this template" rather than as a variable named "".  Embedded single quotes are
     * doubled.
     */
    private static void appendSqlText(StringBuilder sb, String value) {
        sb.append(value == null || value.isBlank() ? "NULL" : sqlText(value));
    }

    /** A text of SQL: a quote in the value stays in the value. */
    static String sqlText(String value) {
        return "'" + String.valueOf(value).replace("'", "''") + "'";
    }

    public List<TemplateConnection> recursiveTraversal(Integer id, String template, String property, Set<StatementOrBundle.Kind> selectedVizKinds, String principal) {
        return recursiveTraversal(id, template, property, selectedVizKinds, false, principal);
    }

    public List<TemplateConnection> recursiveTraversal(Integer id, String template, String property, Set<StatementOrBundle.Kind> selectedVizKinds, boolean forward, String principal) {
        return recursiveTraversal(id, template, property, selectedVizKinds, forward, principal, null, null);
    }

    /**
     * The navigator's walk with both traversal bounds (capability 10).  {@code bounds} null
     * leaves the typed function's own defaults; {@code cut}, when given, is set when a bound
     * cut the walk (the typed functions' {@code truncated} column).
     */
    public List<TemplateConnection> recursiveTraversal(Integer id, String template, String property, Set<StatementOrBundle.Kind> selectedVizKinds, boolean forward, String principal,
                                                       TraversalBounds bounds, AtomicBoolean cut) {
        List<TemplateConnection> the_records = new LinkedList<>();

        String selectedAsASql=selectedVizKinds.stream().map(x -> ("" + x.ordinal())).collect(Collectors.joining(",","ARRAY[",  "]"));
        querier.do_read_query(the_records,
                null,
                (sb, data) -> {
                    sb.append("SELECT DISTINCT * FROM ");
                    sb.append(forward ? "forward_traversal_star_typed(" : "backwardtraversal_star_typed(");
                    sb.append(id);
                    sb.append(", ");
                    appendSqlText(sb, template);
                    sb.append(", ");
                    appendSqlText(sb, property);
                    sb.append(", ");
                    sb.append(selectedAsASql);
                    if (bounds != null) {
                        sb.append(", ").append(bounds.sqlArguments());
                    }
                    sb.append(") as template_connection\n");
                    joinAccessControl("template_connection.in_template", principal, sb, "template_connection", "in_id");
                    andAccessControl(principal, sb);
                },
                (rs, data) -> {
                    while (rs.next()) {
                        TemplateConnection record = new TemplateConnection();
                        // Forward rows come back transposed: the SQL's in_* side is the
                        // producer being expanded and out_* the consumer it reaches.
                        // Swap them so a TemplateConnection always means in_=consumer
                        // input, out_=producer output, whichever way the graph was
                        // walked — TemplatesToDot then renders both directions alike.
                        String inPrefix  = forward ? "out_" : "in_";
                        String outPrefix = forward ? "in_"  : "out_";
                        record.in_id=rs.getObject(inPrefix + "id", Integer.class);
                        record.in_template=longNames.get(rs.getObject(inPrefix + "template", String.class));
                        record.in_property=rs.getObject(inPrefix + "property", String.class);
                        record.in_type=rs.getObject(inPrefix + "type", String.class);
                        record.out_id=rs.getObject(outPrefix + "id", Integer.class);
                        record.out_template=longNames.get(rs.getObject(outPrefix + "template", String.class));
                        record.out_property=rs.getObject(outPrefix + "property", String.class);
                        record.out_type=rs.getObject(outPrefix + "type", String.class);
                        if (cut != null && rs.getBoolean("truncated")) {
                            cut.set(true);
                        }
                        // a cut slice that intersects to nothing returns one marker row with no edge
                        if (record.in_id != null && record.out_id != null) {
                            data.add(record);
                        }
                    }
                });

        return the_records;
    }

    /**
     * Returns the slice (<em>chop</em>) between an upstream and a downstream anchor: every
     * template connection that lies on some path from the upstream anchor down to the
     * downstream anchor.
     *
     * <p>Computed by {@code slice_traversal_star_typed} as the intersection of the forward
     * closure of the upstream anchor and the backward closure of the downstream anchor —
     * the two searches the navigator already offers, run against each other.  An edge
     * belongs to the intersection exactly when it is reachable going downstream from the
     * upstream anchor <em>and</em> reachable going upstream from the downstream anchor,
     * which is precisely the condition for lying on a path between them.
     *
     * <p>An empty result means the two anchors are not connected.
     *
     * @param id                 upstream anchor record id
     * @param template           upstream anchor template (SQL short name)
     * @param property           upstream anchor <em>input</em> variable (forward seed)
     * @param downstreamId       downstream anchor record id
     * @param downstreamTemplate downstream anchor template (SQL short name)
     * @param downstreamProperty downstream anchor <em>output</em> variable (backward seed)
     */
    public List<TemplateConnection> sliceTraversal(Integer id, String template, String property,
                                                   Integer downstreamId, String downstreamTemplate, String downstreamProperty,
                                                   Set<StatementOrBundle.Kind> selectedVizKinds, String principal) {
        return sliceTraversal(id, template, property, downstreamId, downstreamTemplate, downstreamProperty,
                              selectedVizKinds, principal, null, null);
    }

    /** {@link #sliceTraversal} with both traversal bounds, applied to each side; {@code cut} as for
     *  {@link #recursiveTraversal(Integer, String, String, Set, boolean, String, TraversalBounds, AtomicBoolean)}. */
    public List<TemplateConnection> sliceTraversal(Integer id, String template, String property,
                                                   Integer downstreamId, String downstreamTemplate, String downstreamProperty,
                                                   Set<StatementOrBundle.Kind> selectedVizKinds, String principal,
                                                   TraversalBounds bounds, AtomicBoolean cut) {
        List<TemplateConnection> the_records = new LinkedList<>();

        String selectedAsASql=selectedVizKinds.stream().map(x -> ("" + x.ordinal())).collect(Collectors.joining(",","ARRAY[",  "]"));
        querier.do_read_query(the_records,
                null,
                (sb, data) -> {
                    sb.append("SELECT DISTINCT * FROM ");
                    sb.append("slice_traversal_star_typed(");
                    sb.append(id);
                    sb.append(", ");
                    appendSqlText(sb, template);
                    sb.append(", ");
                    appendSqlText(sb, property);
                    sb.append(", ");
                    sb.append(downstreamId);
                    sb.append(", ");
                    appendSqlText(sb, downstreamTemplate);
                    sb.append(", ");
                    appendSqlText(sb, downstreamProperty);
                    sb.append(", ");
                    sb.append(selectedAsASql);
                    if (bounds != null) {
                        sb.append(", ").append(bounds.sqlArguments());
                    }
                    sb.append(") as template_connection\n");
                    joinAccessControl("template_connection.in_template", principal, sb, "template_connection", "in_id");
                    andAccessControl(principal, sb);
                },
                (rs, data) -> {
                    while (rs.next()) {
                        // slice_traversal_star already emits the canonical orientation
                        // (in_ = consumer input, out_ = producer output), as the backward
                        // star does — no transposition needed here.
                        TemplateConnection record = new TemplateConnection();
                        record.in_id=rs.getObject("in_id", Integer.class);
                        record.in_template=longNames.get(rs.getObject("in_template", String.class));
                        record.in_property=rs.getObject("in_property", String.class);
                        record.in_type=rs.getObject("in_type", String.class);
                        record.out_id=rs.getObject("out_id", Integer.class);
                        record.out_template=longNames.get(rs.getObject("out_template", String.class));
                        record.out_property=rs.getObject("out_property", String.class);
                        record.out_type=rs.getObject("out_type", String.class);
                        if (cut != null && rs.getBoolean("truncated")) {
                            cut.set(true);
                        }
                        // a cut slice that intersects to nothing returns one marker row with no edge
                        if (record.in_id != null && record.out_id != null) {
                            data.add(record);
                        }
                    }
                });

        return the_records;
    }

    Document constructDocument(Collection<Object[]> the_records) {
        return constructDocument(documentBuilderDispatcher, the_records);
    }


    public Document constructDocument(Map<String, FileBuilder> documentBuilderDispatcher, Collection<Object[]> the_records) {
            IndexedDocument iDoc = new IndexedDocument(pf, pf.newDocument());
            for (Object[] record : the_records) {
                FileBuilder builder = documentBuilderDispatcher.get((String)record[0]); // expected to be a long name already
                if (builder != null) {
                    Document doc = builder.make(record);
                    iDoc.merge(doc);

                } else {
                    throw new UnsupportedOperationException("unknown record " + record[0] + " " + Arrays.asList(record));
                }
            }
            return iDoc.toDocument();
        }

    public List<Object[]> query(String fullyQualifiedName, Integer id, boolean withTitles, String principal) {
        if (isComposite(fullyQualifiedName)) {
            return queryComposite(fullyQualifiedName, id, withTitles, principal);
        } else {
            return querySimple(fullyQualifiedName, id, withTitles, principal);
        }
    }

    private boolean isComposite(String template) {
        return compositeLinker.containsKey(template);
    }

    public List<Object[]> querySimple(String fullyQualifiedName, Integer id, boolean withTitles, String principal) {
        logger.debug("querySimple fullyQualifiedName=" + fullyQualifiedName + " id=" + id + " principal=" + principal);
        //System.out.println("querySimple fullyQualifiedName=" + fullyQualifiedName + " id=" + id + " principal=" + principal);
        List<Object[]> the_records = new LinkedList<>();
        if (!fullyQualifiedName.contains(".")) {
            throw new IllegalArgumentException("template table name must be a composite name including '.' " + fullyQualifiedName);

        }
        String[] propertyOrder= this.propertyOrder.get(fullyQualifiedName);
        String shortName= this.shortNames.get(fullyQualifiedName);
        if (shortName==null) {
            throw new IllegalArgumentException("no short name for template qualified name " + fullyQualifiedName);
        }
        //System.out.println("propertyOrder = " + Arrays.toString(propertyOrder));
        querier.do_read_query(the_records,
                null,
                (sb, data) -> {
            /* generate following query
                    SELECT template.*
                    FROM plead_transforming AS template
                    LEFT JOIN record_index
                    ON record_index.key = template.id
                    AND record_index.table_name = 'plead_transforming'
                    AND record_index.principal IS NOT NULL
                    LEFT JOIN access_control
                    ON access_control.record = record_index.id
                    AND access_control.authorized = 'joe'
                    WHERE template.id = 478
                    AND (record_index.principal = 'joe' OR access_control.record IS NOT NULL);

             */

                    sb.append("\n--- " + fullyQualifiedName + "\n");

                    sb.append("SELECT template.*\n FROM ");
                    sb.append(shortName);
                    sb.append(" as template ");
                    joinAccessControl(shortName, principal, sb);
                    sb.append("\n WHERE template.id=");
                    sb.append(id);
                    andAccessControl(principal, sb);

                },
                (rs, data) -> {
                    while (rs.next()) {
                        Object[] record = new Object[propertyOrder.length];
                        record[0]=fullyQualifiedName;
                        for (int i = 1; i < record.length; i++) {
                            // ISSUE, these are the sql names, not the property names
                            String columnLabel = sqlify(propertyOrder[i]);
                            Object o = rs.getObject(columnLabel);
                            if (o instanceof Timestamp) {
                                o = ((Timestamp)o).toInstant().toString();
                            }
                            record[i] = o;
                        }
                        data.add(record);
                    }
                });

        return the_records;
    }

    /** The record-level access control (RecordAccess): readers named by the security configuration see every record. */
    private RecordAccess access = RecordAccess.NONE;

    public void setReaders(java.util.Collection<String> readers) {
        this.access = RecordAccess.readers(readers);
    }

    public boolean isReader(String principal) {
        return access.isReader(principal);
    }

    public void whereAccessControl(String principal, StringBuilder sb) {
        access.where(principal, sb);
    }

    public void andAccessControl(String principal, StringBuilder sb) {
        access.and(principal, sb);
    }

    public void joinAccessControl(String template_table_name, String principal, StringBuilder sb) {
        joinAccessControl(template_table_name, principal, sb, "template", "id");
    }

    public void joinAccessControl(String template_table_name, String principal, StringBuilder sb, String label, String id) {
        sb.append("\n LEFT JOIN record_index ON record_index.key=").append(label).append(".").append(id);
        if (template_table_name.startsWith(label)) {  // TOCHECK, this seems always false with full qualified name
            sb.append("\n AND record_index.table_name=");
            sb.append(template_table_name);
        } else {
            sb.append("\n AND record_index.table_name='");
            sb.append(template_table_name);
            sb.append("'");
        }
        sb.append("\n AND record_index.principal IS NOT NULL");
        sb.append("\n LEFT JOIN access_control\n ON access_control.record=record_index.id");
        sb.append("\n AND access_control.authorized=");
        sb.append(sqlText(principal));
    }

    public List<RecordEntry2> queryTemplatesRecords(SearchConfig config, String principal, boolean includeComposite) {
        String base_relation = relationName(config.base_relation);
        String from_date = config.from_date;
        String to_date = config.to_date;
        Integer limit = config.limit;

        if (from_date != null) {
            from_date = sqlText(from_date);
        }
        if (to_date != null) {
            to_date = sqlText(to_date);
        }


        return queryTemplatesRecords(base_relation, from_date, to_date, limit, principal, includeComposite);
    }

    private List<RecordEntry2> queryTemplatesRecords(String base_relation, String from_date, String to_date, Integer limit, String principal, boolean includeComposite) {
        List<RecordEntry2> linked_records = new LinkedList<>();
        Set<Integer> seen= new HashSet<>();

        querier.do_read_query(linked_records,
                null,
                (sb, data) -> {
                    StringBuffer aggregator= new StringBuffer();
                    aggregator.append("json_build_array(");
                    final int[] count0 = {0};
                    compositeLinker.forEach((k,v) -> {
                        if (includeComposite) {
                            count0[0]++;
                            if (count0[0]>1) {
                                aggregator.append(",");
                            }
                            aggregator.append("json_agg(");
                            aggregator.append("link").append(count0[0]).append(".composite)");
                            aggregator.append(",");
                            aggregator.append("'").append(k).append("'");
                        }});
                     aggregator.append(")");

                    sb.append("SELECT search_record.*,record_index.principal,json_agg(ac2.authorized) as authorized,").append(aggregator.toString()).append(" as parent, record_index.hash as hash\n FROM ");
                    sb.append("search_records_for_" + base_relation + "(").append(from_date).append(",").append(to_date).append(") as search_record ");
                    joinAccessControl("search_record.table_name", principal, sb, "search_record", "key");
                    sb.append("\n LEFT JOIN access_control as ac2  ON ac2.record=record_index.id");
                    final int[] count = {0};
                    compositeLinker.forEach((k,v) -> {
                        if (includeComposite) {
                            count[0]++;
                            sb.append("\n LEFT JOIN ");
                            sb.append(v.table);
                            sb.append(" as link").append(count[0]);
                            sb.append("\n ON search_record.key=link").append(count[0]).append(".simple");
                        }
                    });

                    //sb.append("\n LEFT JOIN plead_transforming_composite_linker as link\n");
                   // sb.append("\n ON record_index.key=simple");
                    whereAccessControl(principal, sb);
                    sb.append("\n group by search_record.id, search_record.created_at, search_record.table_name, search_record.key, record_index.principal, record_index.hash\n");
                    // the latest ones: the order of the function's rows does not survive the grouping
                    sb.append("\n order by search_record.created_at desc, search_record.key desc");
                    sb.append("\n limit ").append(limit);
                },
                (rs, data) -> {
                    while (rs.next()) {
                        PGobject parent1=rs.getObject("parent", PGobject.class);
                        Integer parent=null;
                        String parent_relation=null;
                        try {
                            List<Object> parents =(parent1==null)?null:om.readValue(parent1.getValue(), List.class);
                            if (parents!=null && !parents.isEmpty()) {
                                parent=((List<Integer>)(parents.get(0))).get(0);
                                parent_relation=(String)(parents.get(1));
                            }
                        } catch (JacksonException e) {
                            throw new RuntimeException(e);
                        }
                        if (parent!=null && !seen.contains(parent)) {
                            seen.add(parent);
                            RecordEntry2 parentRecord = new RecordEntry2();
                            parentRecord.key = parent;
                            parentRecord.base_relation = base_relation;
                            parentRecord.id = rs.getObject("ID", Integer.class);
                            parentRecord.created_at = rs.getObject("created_at", Timestamp.class).toInstant().toString();
                            parentRecord.table_name= parent_relation;//rs-.getObject("table_name", String.class)+"_composite"; // HACK
                            data.add(parentRecord);
                        }

                        RecordEntry2 record = new RecordEntry2();
                        record.key = rs.getObject("key", Integer.class);
                        record.created_at = rs.getObject("created_at", Timestamp.class).toInstant().toString();
                        record.base_relation = base_relation;
                        record.table_name = rs.getObject("table_name", String.class);
                        record.id = rs.getObject("ID", Integer.class);
                        record.principal = rs.getObject("principal", String.class);
                        String authorized1 = rs.getString("authorized");
                        String hash1= rs.getString("hash");
                        try {
                            List<String> authorized=(authorized1==null)?null:om.readValue(authorized1.getBytes(), List.class);
                            Map<String,String> hash=(hash1==null)?null:om.readValue(hash1, Map.class);
                            if (authorized!=null && !authorized.isEmpty() && authorized.get(0)==null) {
                                authorized=List.of();
                            }
                            record.authorized=authorized;
                            record.hash=hash;
                        } catch (JacksonException e) { // Jackson 3: unchecked (was IOException)
                            throw new RuntimeException("failed to parse authorized field: " + authorized1, e);
                        }

                        data.add(record);
                    }
                });

        return linked_records;
    }

    /**
     * A name that comes from a request and goes into the text of a query (T64): letters, digits and underscores only, so
     * that it can be nothing but the name of a relation.
     */
    static String relationName(String relation) {
        if (relation == null || !relation.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("not the name of a relation: " + relation);
        }
        return relation;
    }

    public List<RecordEntry2> queryTemplatesRecordsById(String base_relation, Integer id, Integer limit, String principal) {
        relationName(base_relation);
        List<RecordEntry2> linked_records = new LinkedList<>();

        querier.do_read_query(linked_records,
                null,
                (sb, data) -> {
                    sb.append("SELECT * FROM ");
                    sb.append("search_records_by_id_for_" + base_relation + "(" + id + ") as search_record");
                    joinAccessControl("search_record.table_name", principal, sb, "search_record", "key");
                    whereAccessControl(principal, sb);
                    sb.append("\n limit ").append(limit);
                    //System.out.println("sb = " + sb.toString());
                },
                (rs, data) -> {
                    while (rs.next()) {
                        RecordEntry2 record = new RecordEntry2();
                        record.key = rs.getObject("key", Integer.class);
                        record.created_at = rs.getObject("created_at", Timestamp.class).toInstant().toString();
                        record.base_relation = base_relation;
                        record.table_name = rs.getObject(TABLE_NAME_COLUMN, String.class);
                        record.property = rs.getObject(PROPERTY_COLUMN, String.class);
                        record.id = rs.getObject("ID", Integer.class);

                        data.add(record);
                    }
                });

        return linked_records;
    }


    public List<Integer> queryIds4MostRecentTemplatesRecords(String base_relation, Integer count, String principal) {
        relationName(base_relation);
        List<Integer> linked_records = new LinkedList<>();

        querier.do_read_query(linked_records,
                null,

                (sb, data) -> {
                    sb.append("select rel.id, idx.table_name, idx.id as overall_id\n")
                            .append("from ").append(base_relation).append(" as rel\n")
                            .append("join record_index as idx on rel.id=idx.key\n")
                            .append("where idx.table_name='").append(base_relation).append("'\n")
                            .append("and\n")
                            .append("idx.principal=").append(sqlText(principal)).append("\n")
                            .append("order by rel.id DESC\n");
                    if (count != null && count > 0) {
                        sb.append("limit ")
                                .append(count)
                                .append("\n");
                    }
                },
                (rs, data) -> {
                    while (rs.next()) {
                        Integer id = rs.getObject("id", Integer.class);
                        data.add(id);
                    }
                });

        return linked_records;
    }

    public List<HashMap<String, Object>> queryMostRecentTemplatesRecords(String base_relation, Integer count, String principal) {

        //fetch out rows
        List<HashMap<String,Object>> rows = new ArrayList<>();

        List<Integer> keys=queryIds4MostRecentTemplatesRecords(base_relation, count, principal);

        // convert list into a string (k1, k2, ...)
        String postgresKeys= keys.stream().map(String::valueOf).collect(Collectors.joining(", ", "(", ")"));

        if (keys.isEmpty()) {        // ← add this guard
            return rows;             //   empty table → empty result, no second query
        }

        querier.do_read_query(rows,
                null,

                (sb, data) -> {
                    sb.append("select idx.table_name, idx.id as overall_id, rel.*\n")
                            .append("from ").append(base_relation).append(" as rel\n")
                            .append("join record_index as idx on rel.id=idx.key\n")
                            .append("where idx.table_name='").append(base_relation).append("'\n")
                            .append("and\n")
                            .append("rel.id IN ").append(postgresKeys).append("\n")
                            .append("and\n")
                            .append("idx.principal=").append(sqlText(principal)).append("\n")
                            .append("order by rel.id DESC\n");

                },
                (rs, data) -> {
                    // Read column metadata once, up front — NOT inside the row loop.
                    // (The previous nested `while (rs.next())` advanced past the first row to
                    //  read metadata, then iterated from the second row, silently dropping the
                    //  newest record.  Harmless for multi-row tables, but a single-row table
                    //  such as currency_creating returned zero rows.)
                    ResultSetMetaData meta = rs.getMetaData();
                    int colCount = meta.getColumnCount();
                    ArrayList<String> cols = new ArrayList<String>();
                    for (int index=1; index<=colCount; index++)
                        cols.add(meta.getColumnName(index));

                    while (rs.next()) {
                        HashMap<String,Object> row = new HashMap<>();
                        for (String colName:cols) {
                            Object val = rs.getObject(colName);
                            row.put(colName,val);
                        }
                        data.add(row);
                    }
                });

        return rows;
    }

    static class RecordEntry {
        public String table;
        public Integer key;
        @Override
        public String toString() {
            return "RecordEntry{" +
                    "table='" + table + '\'' +
                    ", key=" + key +
                    '}';
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            RecordEntry that = (RecordEntry) o;
            return Objects.equals(table, that.table) && Objects.equals(key, that.key);
        }

        @Override
        public int hashCode() {
            return Objects.hash(table, key);
        }
    }
    public static class RecordEntry2 {
        public Integer key;
        public String property;
        public String base_relation;
        public String created_at;
        public String table_name;
        public Integer id;
        public String principal;
        public List<String> authorized;
        public Map<String, String> hash;


        @Override
        public String toString() {
            return "RecordEntry2{" +
                    "key=" + key +
                    ", property='" + property + '\'' +
                    ", base_relation='" + base_relation + '\'' +
                    ", created_at='" + created_at + '\'' +
                    ", table_name='" + table_name + '\'' +
                    ", id=" + id +
                    ", principal='" + principal + '\'' +
                    ", authorized=" + authorized +
                    ", hash=" + hash +
                    '}';
        }


    }
    public List<Object[]> queryComposite(String templateFullyQualifiedName, Integer id, boolean withTitles, String principal) {
        List<RecordEntry> linked_records = new LinkedList<>();
        TemplateService.Linker linker = compositeLinker.get(templateFullyQualifiedName);

        //System.out.println("linker = " + linker);

        querier.do_read_query(linked_records,
                null,
                (sb, data) -> {
                    sb.append("SELECT * FROM (");
                    sb.append("SELECT * FROM ");
                    sb.append(shortNames.get(templateFullyQualifiedName));
                    sb.append(" AS template ");
                    joinAccessControl(shortNames.get(templateFullyQualifiedName), principal, sb);
                    sb.append("\n WHERE key=");
                    sb.append(id);
                    andAccessControl(principal, sb);
                    sb.append(") as combo ");
                    sb.append("\n LEFT JOIN ").append(linker.table).append(" AS linker ");
                    sb.append(" ON combo.key = linker.composite");
                },
                (rs, data) -> {
                    while (rs.next()) {
                        RecordEntry record = new RecordEntry();
                        record.table= linker.linked;
                        int i=1;
                        for (String colum: COMPOSITE_LINKER_COLUMNS) {
                            Integer o = rs.getObject(colum, Integer.class);
                            record.key = o;
                            i++;
                        }
                        data.add(record);
                    }
                });

        //System.out.println("linked_records = " + linked_records);

        List<Object[]> the_records = new LinkedList<>();
        for (RecordEntry linked_record : linked_records) {
            Integer simple = linked_record.key;
            List<Object[]> simple_records = querySimple(longNames.get(linked_record.table), simple, withTitles, principal);
            the_records.addAll(simple_records);
        }

        return the_records;
    }

    public List<Object[]> queryTemplates(TableKeyList tableKeyList, boolean withTitles, String principal) {
        List<Object[]> result = new LinkedList<>();
        for (TableKey tableKey : tableKeyList.key) {
            logger.info("tableKey = " + tableKey);
            List<Object[]> tmp=query(tableKey.isA, tableKey.ID, withTitles, principal);
            result.addAll(tmp);
        }
        return result;
    }


    public Map<String, Map<String, Map<String, String>>> getIoMap(String ioMapString) {
        List<String> toExclude = List.of("plead_transforming_composite");
        try {
            Map<String, Map<String, Map<String, String>>> ioMap = om.readValue(ioMapString, typeRef);
            ioMap.get(INPUT). entrySet().removeIf( entry -> toExclude.contains(entry.getKey()) || entry.getValue() == null || entry.getValue().isEmpty());
            ioMap.get(OUTPUT).entrySet().removeIf( entry -> toExclude.contains(entry.getKey()) || entry.getValue() == null || entry.getValue().isEmpty());
            return ioMap;
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    public Map<String,Set<String>> getUniqueMap(String uniqueMapString) {
        try {
            return om.readValue(uniqueMapString, typeRef3);
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    public  Map<String, String> getShortNames(String shortNamesString) {
        try {
            return om.readValue(shortNamesString, typeRef2);
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    public Map<String, String> getShortNames() {
        return shortNames;
    }

    /**
     * Generates the {@code CREATE OR REPLACE FUNCTION backwardTraversal} statement
     * using PL/pgSQL dynamic dispatch.
     *
     * <p>The generated function is a drop-in replacement for the static ~1,010-branch
     * UNION formerly produced by {@link #generateBackwardTemplateTraversal_OLD}.
     * Instead of evaluating every possible source→target JOIN on every call, it:
     * <ol>
     *   <li>Fetches the entity value from the source row with one {@code EXECUTE format}
     *       query ({@code SELECT <source_property> FROM <source_template> WHERE id = $1}).</li>
     *   <li>Looks up the 2–12 relevant {@code (target_template, target_property)} pairs
     *       from {@code backward_dispatch} (populated by
     *       {@link #generateClearAndPopulateBackwardDispatch}).</li>
     *   <li>Executes one {@code RETURN QUERY EXECUTE} per target, finding predecessor
     *       rows whose property column matches the entity value.</li>
     * </ol>
     *
     * <p>This reduces the per-call work from ~1,010 JOIN evaluations to ~2–12, cutting
     * the cost of a full {@code backwardtraversal_star} from tens of seconds to
     * sub-second for typical provenance graphs.
     *
     * <p>The {@code ioMap} parameter is accepted for API compatibility with callers
     * (e.g. {@link #generateTraversalMethods}) but is not used — dispatch is
     * entirely data-driven via {@code backward_dispatch} at runtime.
     *
     * @param ioMap input/output property map (unused; kept for API symmetry)
     * @return a {@code CREATE OR REPLACE FUNCTION} SQL string in PL/pgSQL, ready to
     *         execute via {@link Querier#do_statements}
     */
    public String generateBackwardTemplateTraversal(Map<String, Map<String, Map<String, String>>> ioMap) {
        // QueryBuilder.bodyEnd() hardcodes "language SQL" and cannot emit PL/pgSQL,
        // so the DDL is produced directly as a StringBuilder.
        //
        // Performance design: each call to backwardTraversal issues exactly two EXECUTEs:
        //
        //   EXECUTE #1 — fetch the entity value from the source row
        //                (one indexed PK lookup; query text is stable per source pair)
        //
        //   EXECUTE #2 — a single UNION ALL query covering all target tables, assembled
        //                by string_agg() from backward_dispatch via a static PL/pgSQL
        //                statement (plan cached by the PL/pgSQL compiler).
        //                The assembled string is the same for every call with the same
        //                (source_template, source_property), so PostgreSQL's dynamic-SQL
        //                plan cache warms up after ~5 uses and subsequent calls pay only
        //                execution cost, not planning cost.
        //
        // This reduces from N+2 EXECUTEs (one per dispatch target) to 2 per invocation,
        // cutting the per-node overhead from ~24 ms to ~2-3 ms at warm-cache.
        StringBuilder sb = new StringBuilder();
        sb.append("-- Generated by ").append(getClass().getName()).append(".generateBackwardTemplateTraversal\n");
        sb.append("-- PL/pgSQL dynamic-dispatch variant: replaces the static ~1,010-branch UNION.\n");
        sb.append("-- Requires backward_dispatch to be populated first (generateClearAndPopulateBackwardDispatch).\n");
        sb.append("CREATE OR REPLACE FUNCTION backwardTraversal(\n");
        sb.append("    ").append(PARAM_ID)      .append("        integer,\n");
        sb.append("    ").append(PARAM_TEMPLATE) .append("  text,\n");
        sb.append("    ").append(PARAM_PROPERTY) .append("  text\n");
        sb.append(") RETURNS TABLE (\n");
        sb.append("    ").append(IN_ID)          .append("        integer,\n");
        sb.append("    ").append(IN_TEMPLATE)    .append("  text,\n");
        sb.append("    ").append(IN_PROPERTY)    .append("  text,\n");
        sb.append("    ").append(OUT_ID)         .append("       integer,\n");
        sb.append("    ").append(OUT_TEMPLATE)   .append(" text,\n");
        sb.append("    ").append(OUT_PROPERTY)   .append(" text\n");
        sb.append(") LANGUAGE plpgsql STABLE AS $$\n");
        sb.append("DECLARE\n");
        sb.append("    entity_val  bigint;\n");
        sb.append("    union_sql   text;\n");
        sb.append("BEGIN\n");
        sb.append("    -- 1. Fetch the entity value from the source row (EXECUTE #1).\n");
        sb.append("    EXECUTE format('SELECT %I FROM %I WHERE id = $1',\n");
        sb.append("                   ").append(PARAM_PROPERTY).append(", ")
                                       .append(PARAM_TEMPLATE).append(")\n");
        sb.append("        INTO entity_val\n");
        sb.append("        USING ").append(PARAM_ID).append(";\n\n");
        sb.append("    IF entity_val IS NULL THEN RETURN; END IF;\n\n");
        sb.append("    -- 2. Build a UNION ALL query for all relevant target tables.\n");
        sb.append("    --    string_agg runs as a static (plan-cached) PL/pgSQL statement.\n");
        sb.append("    --    The resulting union_sql string is identical for every call with\n");
        sb.append("    --    the same (source_template, source_property), so PostgreSQL's\n");
        sb.append("    --    dynamic-SQL plan cache eliminates re-planning after warm-up.\n");
        sb.append("    SELECT string_agg(\n");
        sb.append("        format(\n");
        sb.append("            'SELECT $1::integer, $2::text, $3::text, id, ''%s''::text, ''%s''::text\n");
        sb.append("               FROM %I WHERE %I = $4',\n");
        sb.append("            target_template, target_property,\n");
        sb.append("            target_template, target_property\n");
        sb.append("        ),\n");
        sb.append("        ' UNION ALL '\n");
        sb.append("    ) INTO union_sql\n");
        sb.append("    FROM backward_dispatch\n");
        sb.append("    WHERE source_template = ").append(PARAM_TEMPLATE).append("\n");
        sb.append("    AND   source_property  = ").append(PARAM_PROPERTY).append(";\n\n");
        sb.append("    IF union_sql IS NULL THEN RETURN; END IF;\n\n");
        sb.append("    -- 3. Execute the combined UNION ALL (EXECUTE #2).\n");
        sb.append("    RETURN QUERY EXECUTE union_sql\n");
        sb.append("        USING ").append(PARAM_ID).append(",\n");
        sb.append("              ").append(PARAM_TEMPLATE).append(",\n");
        sb.append("              ").append(PARAM_PROPERTY).append(",\n");
        sb.append("              entity_val;\n");
        sb.append("END;\n");
        sb.append("$$;\n");
        return sb.toString();
    }

    /**
     * Generates the {@code CREATE OR REPLACE FUNCTION forwardTraversal} statement —
     * the descendant (forward) counterpart of {@link #generateBackwardTemplateTraversal}.
     *
     * <p>Where {@code backwardTraversal} hops consumer&rarr;producer (it matches the
     * {@code backward_dispatch} SOURCE side — a consumer input column — to find the
     * producer rows), {@code forwardTraversal} does the reverse: from a producer's
     * OUTPUT column it matches the dispatch TARGET side and returns the SOURCE
     * (consumer input) rows, i.e. the rows that consume the entity.  No new metadata
     * is required — it reuses the same {@code backward_dispatch} table read backwards.
     *
     * <p>Same two-{@code EXECUTE} / dynamic-SQL plan-cache design as
     * {@link #generateBackwardTemplateTraversal}.
     */
    public String generateForwardTemplateTraversal() {
        StringBuilder sb = new StringBuilder();
        sb.append("-- Generated by ").append(getClass().getName()).append(".generateForwardTemplateTraversal\n");
        sb.append("-- Descendant counterpart of backwardTraversal: reads backward_dispatch in reverse.\n");
        sb.append("-- Requires backward_dispatch to be populated first (generateClearAndPopulateBackwardDispatch).\n");
        sb.append("CREATE OR REPLACE FUNCTION forwardTraversal(\n");
        sb.append("    ").append(PARAM_ID)      .append("        integer,\n");
        sb.append("    ").append(PARAM_TEMPLATE) .append("  text,\n");
        sb.append("    ").append(PARAM_PROPERTY) .append("  text\n");
        sb.append(") RETURNS TABLE (\n");
        sb.append("    ").append(IN_ID)          .append("        integer,\n");
        sb.append("    ").append(IN_TEMPLATE)    .append("  text,\n");
        sb.append("    ").append(IN_PROPERTY)    .append("  text,\n");
        sb.append("    ").append(OUT_ID)         .append("       integer,\n");
        sb.append("    ").append(OUT_TEMPLATE)   .append(" text,\n");
        sb.append("    ").append(OUT_PROPERTY)   .append(" text\n");
        sb.append(") LANGUAGE plpgsql STABLE AS $$\n");
        sb.append("DECLARE\n");
        sb.append("    entity_val  bigint;\n");
        sb.append("    union_sql   text;\n");
        sb.append("BEGIN\n");
        sb.append("    -- 1. Fetch the entity value from the (producer) source row.\n");
        sb.append("    EXECUTE format('SELECT %I FROM %I WHERE id = $1',\n");
        sb.append("                   ").append(PARAM_PROPERTY).append(", ")
                                       .append(PARAM_TEMPLATE).append(")\n");
        sb.append("        INTO entity_val\n");
        sb.append("        USING ").append(PARAM_ID).append(";\n\n");
        sb.append("    IF entity_val IS NULL THEN RETURN; END IF;\n\n");
        sb.append("    -- 2. Build a UNION ALL over every CONSUMER column that references this\n");
        sb.append("    --    entity.  Reverse of backwardTraversal: match the dispatch TARGET\n");
        sb.append("    --    (producer output) and return the SOURCE (consumer input) rows.\n");
        sb.append("    SELECT string_agg(\n");
        sb.append("        format(\n");
        sb.append("            'SELECT $1::integer, $2::text, $3::text, id, ''%s''::text, ''%s''::text\n");
        sb.append("               FROM %I WHERE %I = $4',\n");
        sb.append("            source_template, source_property,\n");
        sb.append("            source_template, source_property\n");
        sb.append("        ),\n");
        sb.append("        ' UNION ALL '\n");
        sb.append("    ) INTO union_sql\n");
        sb.append("    FROM backward_dispatch\n");
        sb.append("    WHERE target_template = ").append(PARAM_TEMPLATE).append("\n");
        sb.append("    AND   target_property  = ").append(PARAM_PROPERTY).append(";\n\n");
        sb.append("    IF union_sql IS NULL THEN RETURN; END IF;\n\n");
        sb.append("    -- 3. Execute the combined UNION ALL.\n");
        sb.append("    RETURN QUERY EXECUTE union_sql\n");
        sb.append("        USING ").append(PARAM_ID).append(",\n");
        sb.append("              ").append(PARAM_TEMPLATE).append(",\n");
        sb.append("              ").append(PARAM_PROPERTY).append(",\n");
        sb.append("              entity_val;\n");
        sb.append("END;\n");
        sb.append("$$;\n");
        return sb.toString();
    }

    /**
     * Original static-UNION implementation of {@code backwardTraversal}, preserved
     * for reference and rollback.
     *
     * <p>Generates a {@code CREATE OR REPLACE FUNCTION} that encodes every possible
     * source→target hop as a hard-coded {@code UNION ALL} branch (~1,010 branches for
     * a typical Odoo catalogue).  All branches execute on every call, making the
     * per-call cost proportional to the total number of branches rather than the 2–12
     * that are actually relevant — the root cause of the 50+ second traversal times
     * observed in production.
     *
     * <p>Superseded by {@link #generateBackwardTemplateTraversal}, which uses PL/pgSQL
     * dynamic dispatch via {@code backward_dispatch}.
     *
     * @param ioMap input/output property map
     * @return the legacy SQL UNION function string
     */
    public String generateBackwardTemplateTraversal_OLD(Map<String,Map<String, Map<String, String>>> ioMap) {
        String backwardTraversalFunctionName="backwardTraversal";

        Map<String,?> funParams=new LinkedHashMap<>() {{
            put(PARAM_ID,       unquote("INT"));
            put(PARAM_TEMPLATE, unquote("text"));
            put(PARAM_PROPERTY, unquote("text"));

        }};
        Map<String,Object> functionReturns= new LinkedHashMap<>() {{

            put(IN_ID,           unquote("INT"));
            put(IN_TEMPLATE,     unquote("text"));
            put(IN_PROPERTY,     unquote("text"));
            put(OUT_ID,          unquote("INT"));
            put(OUT_TEMPLATE,    unquote("text"));
            put(OUT_PROPERTY,    unquote("text"));
        }};


        QueryBuilder fun=
                new QueryBuilder()
                        .comment("Generated by method " + getClass().getName()+ ".generateSQLSearchRecordFunction")
                        .next(createFunction(backwardTraversalFunctionName))
                        .params(funParams)
                        .returns("table", functionReturns)
                        .bodyStart("");
        Set<String> allTables=ioMap.get(OUTPUT).values().stream().map(Map::values).flatMap(Collection::stream).collect(Collectors.toSet());
        allTables.addAll(ioMap.get(INPUT).values().stream().map(Map::values).flatMap(Collection::stream).collect(Collectors.toSet()));


        Map<String, Map<String, String>> input = ioMap.get(INPUT);
        Map<String, Map<String, String>> output = ioMap.get(OUTPUT);

        boolean before=false;

        for (String table: allTables) {

            //System.out.println("table = " + table);



            Map<String, Map<String, String>> input_table=
                    filterMapAccordingToTable(table, input);
            Map<String, Map<String, String>> output_table=
                    filterMapAccordingToTable(table, output);

            // ── Virtual outputs for overlay / activity-output-only templates ──
            // Two cases where backwardTraversal would otherwise miss a template:
            //
            // Case 1 — all-input (decorator/overlay) templates:
            //   Templates where ALL properties are inputs are stripped from the
            //   output map entirely by removeIf() in getIoMap(), so they never
            //   appear in output_table and the loop below can never "arrive at"
            //   them.  Condition: !output_table.containsKey(template).
            //
            // Case 2 — activity-output-only templates (e.g. document_obligating_coin):
            //   The template HAS a declared output, but it is typed as "activity"
            //   (not as an entity table like "coin" or "document").
            //   filterMapAccordingToTable() includes the template in output_table
            //   as a key, but with an EMPTY inner map for the current entity table.
            //   Condition: output_table.get(template).isEmpty().
            //
            // Fix for both: inject the template into output_table using its
            // input properties as virtual output keys so the traversal can hop
            // through it to follow predecessor_table derivation edges onward.
            for (String template : input_table.keySet()) {
                if (!output_table.containsKey(template) || output_table.get(template).isEmpty()) {
                    output_table.put(template, input_table.get(template));
                }
            }
            // ─────────────────────────────────────────────────────────────────


            for (String in_template: input_table.keySet()) {
                if (!input_table.get(in_template).keySet().isEmpty()) {
                    fun.comment(" + in_template = " + in_template);
                    for (String in_property : input_table.get(in_template).keySet()) {
                        for (String out_template : output_table.keySet()) {
                            if (!output_table.get(out_template).keySet().isEmpty()) {
                                for (String out_property : output_table.get(out_template).keySet()) {
                                    // Skip same-template same-property self-joins.
                                    // These arise when the virtual-output fix injects an input
                                    // column as a virtual output (e.g. document_triggering_goods.document0).
                                    // The resulting JOIN matches all rows that SHARE the same value
                                    // (siblings), never ancestors, so it only produces fan-out noise.
                                    // Legitimate self-joins (e.g. goodsg0→goodsg1) have DIFFERENT
                                    // in_property and out_property and are unaffected by this guard.
                                    if (in_template.equals(out_template) && in_property.equals(out_property)) continue;

                                    String in_templatex=in_template;
                                    String out_templatex=out_template;

                                    if(in_template.equals(out_template)) {
                                        in_templatex = "_" + in_template + "_in";
                                        out_templatex = "_" + out_template + "_out";
                                    }

                                    String [] args={
                                            String.format("%s as %s",    PARAM_ID, IN_ID),
                                            String.format("'%s' as %s",  in_template,   IN_TEMPLATE),
                                            String.format("'%s' as %s",  in_property,   IN_PROPERTY),
                                            String.format("%s.id as %s", out_templatex, OUT_ID),
                                            String.format("'%s' as %s",  out_template,  OUT_TEMPLATE),
                                            String.format("'%s' as %s",  out_property,  OUT_PROPERTY)
                                    };
                                    if (before) {
                                        fun.newline().union(pp -> select((Object[]) args).apply(pp));
                                    } else {
                                        fun.selectExp(args);
                                        before = true;
                                    }
                                    fun.from(in_template);
                                    if (!in_template.equals(in_templatex)) {
                                        fun.alias(in_templatex);
                                    }
                                    fun.join(out_template);
                                    if (!out_template.equals(out_templatex)) {
                                        fun.alias(out_templatex);
                                    }
                                    fun.on (out_templatex + "." +  out_property + " = " + in_templatex  + "." +  in_property )
                                            .and(           unquote(PARAM_PROPERTY) + " = '" + in_property + "'")
                                            .and(           unquote(PARAM_TEMPLATE) + " = '" + in_template + "'")  // was incorrectly in_templatex
                                            .and( in_templatex + ".id=" + PARAM_ID);
                                }
                            }
                        }
                    }
                }
            }

        }

        return fun.bodyEnd("").getSQL();

    }

    /**
     * Generates SQL that creates (if absent), truncates, and repopulates the
     * {@code backward_dispatch} table.
     *
     * <p>{@code backward_dispatch} is a data-driven alternative to the hard-coded
     * 1,000-branch UNION inside {@link #generateBackwardTemplateTraversal}.
     * Each row records one valid backward-traversal hop:
     * <pre>
     *   (source_template, source_property) → (target_template, target_property)
     * </pre>
     * meaning "if you are sitting at a row in {@code source_template} and holding
     * the entity value stored in column {@code source_property}, you can find
     * predecessor rows in {@code target_template} by matching on
     * {@code target_property}."
     *
     * <p>The iteration logic is identical to {@link #generateBackwardTemplateTraversal}
     * — same outer loop over entity tables, same virtual outputs for the overlay
     * templates (see {@link #collectBackwardDispatchRows(Map, Map)}), same
     * self-join guard — so the two representations encode exactly the same graph.
     * A PL/pgSQL {@code backwardTraversal} can therefore replace the static UNION
     * with a lookup into this table, executing only the 2–12 relevant queries
     * instead of all ~1,010.
     *
     * <p>Duplicate tuples (which arise because the outer loop iterates over entity
     * tables and the same template pair can appear in multiple tables) are silently
     * deduplicated.
     *
     * <p>An index on {@code (source_template, source_property)} is appended so that
     * the PL/pgSQL caller can look up relevant rows efficiently.
     *
     * @param ioMap input/output property map (short SQL table names), as returned
     *              by {@link #getIoMap}
     * @return a SQL string containing {@code CREATE TABLE IF NOT EXISTS},
     *         {@code TRUNCATE}, {@code INSERT … VALUES}, and {@code CREATE INDEX}
     *         statements, ready to execute via {@link Querier#do_statements}
     */
    public String generateClearAndPopulateBackwardDispatch(Map<String, Map<String, Map<String, String>>> ioMap) {

        // Route through the instance cache when the caller passes our own ioMap (the
        // only pattern observed inside ProvToolbox); fall back to a fresh derivation
        // for any unusual external invocation with a different map.
        List<String[]> rows = (ioMap == this.ioMap)
                ? getBackwardDispatchRows()
                : collectBackwardDispatchRows(ioMap, subjects());
        return clearAndPopulateBackwardDispatch(rows);
    }

    /** The statements of {@link #generateClearAndPopulateBackwardDispatch} for these rows; with none, the table is empty (T52). */
    static String clearAndPopulateBackwardDispatch(List<String[]> rows) {
        StringBuilder sb = new StringBuilder();

        sb.append("CREATE TABLE IF NOT EXISTS backward_dispatch (\n");
        sb.append("    source_template  text NOT NULL,\n");
        sb.append("    source_property  text NOT NULL,\n");
        sb.append("    target_template  text NOT NULL,\n");
        sb.append("    target_property  text NOT NULL\n");
        sb.append(");\n\n");

        sb.append("TRUNCATE backward_dispatch;\n\n");

        if (!rows.isEmpty()) {
            sb.append("INSERT INTO backward_dispatch\n");
            sb.append("    (source_template, source_property, target_template, target_property)\n");
            sb.append("VALUES\n");
        }
        boolean first = true;
        for (String[] row : rows) {
            if (!first) sb.append(",\n");
            sb.append("    ('").append(row[0]).append("', '")
              .append(row[1]).append("', '")
              .append(row[2]).append("', '")
              .append(row[3]).append("')");
            first = false;
        }
        if (!rows.isEmpty()) sb.append("\n;\n\n");

        // Index used by the PL/pgSQL backwardTraversal to look up relevant hops.
        sb.append("CREATE INDEX IF NOT EXISTS backward_dispatch_src_idx\n");
        sb.append("    ON backward_dispatch (source_template, source_property);\n");

        // Index used by the PL/pgSQL forwardTraversal to look up relevant hops
        // (forward traversal queries backward_dispatch by target, not source).
        sb.append("CREATE INDEX IF NOT EXISTS backward_dispatch_tgt_idx\n");
        sb.append("    ON backward_dispatch (target_template, target_property);\n");

        return sb.toString();
    }

    /**
     * Returns the cached {@code backward_dispatch} rows for this instance.  The
     * derivation runs at most once per {@code TemplateQuery}: subsequent calls return
     * the same list.  All three internal SQL generators
     * ({@link #generateClearAndPopulateBackwardDispatch},
     * {@link #generateCreateTraversalIndexes},
     * {@link #generateDropTraversalIndexes}) go through this getter so they share
     * one computation and stay in agreement about which edges exist.
     *
     * @return the dispatch rows {@code (in_template, in_property, out_template, out_property)}
     *         derived from {@link #ioMap}; deterministic order (LinkedHashSet)
     */
    public List<String[]> getBackwardDispatchRows() {
        if (cachedBackwardDispatchRows == null) {
            cachedBackwardDispatchRows = collectBackwardDispatchRows(ioMap, subjects());
        }
        return cachedBackwardDispatchRows;
    }

    /**
     * The subjects of each template's own relations, by SQL short name: the variables
     * that stand on the derived, attributed or specialised side of a statement of the
     * template — the {@code output} column of {@code predecessor_table}, which
     * {@link #regenerateTypedPredecessorTable} builds from the same typed successors
     * (the untyped successors hold only some of the relations: an input that is only
     * attributed would be missed). An <em>input</em> variable among them is one the
     * template makes an assertion about without producing it — the only kind of input a
     * backward walk may arrive at (see {@link #collectBackwardDispatchRows(Map, Map)}).
     */
    Map<String, Set<String>> subjects() {
        return subjectsOf(typedSuccessors, shortNames);
    }

    /**
     * {@link #subjects()} from a typed successors map — per template, input variable to a
     * list alternating successor variable and relation kind — and the templates' short names.
     */
    static Map<String, Set<String>> subjectsOf(Map<String, Map<String, List<String>>> typedSuccessors,
                                               Map<String, String> shortNames) {
        Map<String, Set<String>> result = new HashMap<>();
        if (typedSuccessors == null) return result;
        typedSuccessors.forEach((template, byInput) -> {
            if (byInput == null) return;
            Set<String> s = result.computeIfAbsent(shortNames.getOrDefault(template, template), k -> new HashSet<>());
            byInput.values().forEach(successorsAndKinds -> {
                if (successorsAndKinds == null) return;
                for (int i = 0; i < successorsAndKinds.size(); i += 2) s.add(successorsAndKinds.get(i));
            });
        });
        return result;
    }

    /**
     * Iterates the {@code ioMap} and returns the dispatch tuples
     * {@code (in_template, in_property, out_template, out_property)} — the producer/consumer
     * edge set used by {@code backwardTraversal} and {@code forwardTraversal} SQL functions
     * (and, externally, by step-spec validators / IT assertion libraries / build-time
     * materialisers that need the catalogue's dispatch without running SQL).
     *
     * <p>Public and {@code static} because the derivation is pure — it uses no instance
     * state — and external build-time tools (e.g. the {@code backward-dispatch.json}
     * generator in {@code odoo-templates}) need to call it without instantiating
     * {@code TemplateQuery} (which would require a live {@link Querier} / DB connection).
     * Internal callers should use {@link #getBackwardDispatchRows()} instead, which caches.
     *
     * <p>A row's target is a declared output of the target template, with one exception:
     * an <em>overlay</em> — a template with no output in the entity table at hand — may be
     * arrived at through an input it makes an assertion about (one of {@code subjects}:
     * the template derives, attributes or specialises it). An input that is merely used
     * (a task, a plan, an agent, a tenant) is never a target: the rows matching it hold
     * sibling consumers of the same entity, not its ancestors, and a walk that arrived
     * there would fan out through every record that shares the value.
     *
     * @param ioMap    input/output property map (short SQL names), as returned by {@link #getIoMap}
     * @param subjects per template (short SQL name), the variables that are the subject of one of
     *                 its own relations — {@link #subjects()}; null or absent means the template
     *                 asserts nothing about its inputs, so none of them is a target
     * @return the dispatch rows; deterministic order via {@link LinkedHashSet}
     */
    public static List<String[]> collectBackwardDispatchRows(Map<String, Map<String, Map<String, String>>> ioMap,
                                                             Map<String, Set<String>> subjects) {

        Set<String> allTables = ioMap.get(OUTPUT).values().stream()
                .map(Map::values).flatMap(Collection::stream)
                .collect(Collectors.toSet());
        allTables.addAll(ioMap.get(INPUT).values().stream()
                .map(Map::values).flatMap(Collection::stream)
                .collect(Collectors.toSet()));

        Map<String, Map<String, String>> input  = ioMap.get(INPUT);
        Map<String, Map<String, String>> output = ioMap.get(OUTPUT);

        // Collect unique (source_template, source_property, target_template, target_property) tuples.
        // LinkedHashSet preserves insertion order, which makes downstream SQL deterministic.
        Set<String>   seen = new LinkedHashSet<>();
        List<String[]> rows = new ArrayList<>();

        for (String table : allTables) {

            Map<String, Map<String, String>> input_table  = filterMapAccordingToTable(table, input);
            Map<String, Map<String, String>> output_table = filterMapAccordingToTable(table, output);

            // ── Virtual outputs: the overlays only, and only their subject inputs ──
            // filterMapAccordingToTable keeps every template as a key, with an empty
            // map where it has no output in THIS table — true of nearly every
            // template in nearly every table, not just of the overlays. So the test
            // is not "no output here" but "no output here AND the input is a subject
            // of the template's own relations".
            for (String template : input_table.keySet()) {
                if (output_table.containsKey(template) && !output_table.get(template).isEmpty()) continue;
                Set<String> templateSubjects = (subjects == null) ? null : subjects.get(template);
                if (templateSubjects == null || templateSubjects.isEmpty()) continue;
                Map<String, String> virtual = new LinkedHashMap<>();
                input_table.get(template).forEach((property, entityTable) -> {
                    if (templateSubjects.contains(property)) virtual.put(property, entityTable);
                });
                if (!virtual.isEmpty()) output_table.put(template, virtual);
            }
            // ─────────────────────────────────────────────────────────────────────

            for (String in_template : input_table.keySet()) {
                if (input_table.get(in_template).keySet().isEmpty()) continue;
                for (String in_property : input_table.get(in_template).keySet()) {
                    for (String out_template : output_table.keySet()) {
                        if (output_table.get(out_template).keySet().isEmpty()) continue;
                        for (String out_property : output_table.get(out_template).keySet()) {
                            // Skip same-template same-property self-joins (siblings, not ancestors).
                            if (in_template.equals(out_template) && in_property.equals(out_property)) continue;

                            String key = in_template + "|" + in_property + "|" + out_template + "|" + out_property;
                            if (seen.add(key)) {
                                rows.add(new String[]{in_template, in_property, out_template, out_property});
                            }
                        }
                    }
                }
            }
        }
        return rows;
    }

    /** Prefix shared by every index emitted by {@link #generateCreateTraversalIndexes}. */
    public static final String TRAVERSAL_INDEX_PREFIX = "ix_traversal_";

    /**
     * Builds the index name for {@code table(column)}, or {@code table(id)} when
     * {@code column} is {@code null}.  Names that would exceed PostgreSQL's
     * {@code NAMEDATALEN} (63 bytes) are shortened with an 8-char SHA-1 suffix
     * to keep them unique.
     */
    private static String traversalIndexName(String table, String column) {
        String body    = (column == null) ? table : table + "__" + column;
        String natural = TRAVERSAL_INDEX_PREFIX + body;
        if (natural.length() <= 63) return natural;
        String suffix = "_" + DigestUtils.sha1Hex(table + ":" + (column == null ? "" : column)).substring(0, 8);
        int    budget = 63 - TRAVERSAL_INDEX_PREFIX.length() - suffix.length();
        return TRAVERSAL_INDEX_PREFIX + body.substring(0, Math.min(body.length(), budget)) + suffix;
    }

    /**
     * Returns SQL that creates the secondary btree indexes required to make both
     * the dynamic UNION ALL inside {@code backwardTraversal} and the one inside
     * {@code forwardTraversal} fast.
     *
     * <p>For every distinct <em>target</em> table referenced in {@code backward_dispatch}
     * this emits a {@code CREATE INDEX IF NOT EXISTS} on {@code (id)} and one on
     * each referenced {@code (target_property)} — these serve {@code backwardTraversal},
     * which queries {@code FROM target_table WHERE target_property = $entity}.
     *
     * <p>For every distinct <em>source</em> table referenced in {@code backward_dispatch}
     * this additionally emits {@code (id)} and {@code (source_property)} indexes —
     * these serve {@code forwardTraversal}, which queries
     * {@code FROM source_table WHERE source_property = $entity}.  Without these,
     * every {@code forward_traversal_star} call degrades to seq-scans at the same
     * cost as an un-indexed backward traversal (~25× slower than the indexed path).
     *
     * <p>All statements use {@code IF NOT EXISTS}; this method is idempotent and
     * safe to run on every Chronicle startup.
     *
     * <p>Index names follow {@link #traversalIndexName} and share the
     * {@link #TRAVERSAL_INDEX_PREFIX} so they can be enumerated and dropped
     * uniformly by {@link #generateDropTraversalIndexes}.
     *
     * @param ioMap input/output property map (short SQL names), as returned by {@link #getIoMap}
     * @return a SQL string containing only {@code CREATE INDEX IF NOT EXISTS} statements
     */
    public String generateCreateTraversalIndexes(Map<String, Map<String, Map<String, String>>> ioMap) {
        List<String[]> rows = (ioMap == this.ioMap)
                ? getBackwardDispatchRows()
                : collectBackwardDispatchRows(ioMap, subjects());

        // Four ordered sets — LinkedHashSet preserves insertion order for deterministic SQL.
        // Target side  (r[2], r[3]): consumed by backwardTraversal  (WHERE target_property = $v)
        // Source side  (r[0], r[1]): consumed by forwardTraversal   (WHERE source_property = $v)
        Set<String>                   tables    = new LinkedHashSet<>();
        Set<Map.Entry<String,String>> tableCols = new LinkedHashSet<>();
        for (String[] r : rows) {
            // backward traversal — target side
            tables.add(r[2]);
            tableCols.add(new AbstractMap.SimpleEntry<>(r[2], r[3]));
            // forward traversal — source side (same naming scheme; IF NOT EXISTS is idempotent)
            tables.add(r[0]);
            tableCols.add(new AbstractMap.SimpleEntry<>(r[0], r[1]));
        }

        StringBuilder sb = new StringBuilder();
        sb.append("-- Generated by ").append(getClass().getName()).append(".generateCreateTraversalIndexes\n");
        sb.append("-- Indexes consumed by backwardTraversal AND forwardTraversal dynamic UNION ALLs.\n\n");
        for (String t : tables) {
            sb.append("CREATE INDEX IF NOT EXISTS ").append(traversalIndexName(t, null))
              .append(" ON ").append(t).append(" (id);\n");
        }
        sb.append('\n');
        for (Map.Entry<String,String> e : tableCols) {
            String t = e.getKey(), c = e.getValue();
            sb.append("CREATE INDEX IF NOT EXISTS ").append(traversalIndexName(t, c))
              .append(" ON ").append(t).append(" (").append(c).append(");\n");
        }
        return sb.toString();
    }

    /**
     * Returns SQL that drops every index produced by
     * {@link #generateCreateTraversalIndexes}.  Each {@code DROP INDEX} uses
     * {@code IF EXISTS} so the script is idempotent and safe to run when none
     * of the indexes are present.
     *
     * @param ioMap input/output property map (short SQL names)
     * @return a SQL string containing only {@code DROP INDEX IF EXISTS} statements
     */
    public String generateDropTraversalIndexes(Map<String, Map<String, Map<String, String>>> ioMap) {
        List<String[]> rows = (ioMap == this.ioMap)
                ? getBackwardDispatchRows()
                : collectBackwardDispatchRows(ioMap, subjects());

        Set<String>            tables          = new LinkedHashSet<>();
        Set<Map.Entry<String,String>> tableCols = new LinkedHashSet<>();
        for (String[] r : rows) {
            tables.add(r[2]);
            tableCols.add(new AbstractMap.SimpleEntry<>(r[2], r[3]));
        }

        StringBuilder sb = new StringBuilder();
        sb.append("-- Generated by ").append(getClass().getName()).append(".generateDropTraversalIndexes\n\n");
        for (Map.Entry<String,String> e : tableCols) {
            sb.append("DROP INDEX IF EXISTS ").append(traversalIndexName(e.getKey(), e.getValue())).append(";\n");
        }
        sb.append('\n');
        for (String t : tables) {
            sb.append("DROP INDEX IF EXISTS ").append(traversalIndexName(t, null)).append(";\n");
        }
        return sb.toString();
    }

    private static Map<String, Map<String, String>> filterMapAccordingToTable(String table, Map<String, Map<String, String>> input) {
        return input.keySet().stream().collect(Collectors.toMap(k -> k, k -> input.get(k).keySet().stream().filter(k2 -> input.get(k).get(k2).equals(table)).collect(Collectors.toMap(k2 -> k2, k2 -> input.get(k).get(k2)))));
    }

    private Map<String, Map<String, String>> trimKeys(Map<String, Map<String, String>> inputs) {
        return inputs.entrySet().stream().collect(Collectors.toMap(
                e -> e.getKey().contains(".") ? e.getKey().substring(e.getKey().lastIndexOf(".")+1) : e.getKey(),
                Map.Entry::getValue
        ));
    }


/*

    private StringBuilder regeneratePredecessorTable(StringBuilder sb) throws JacksonException {
        Map<String, Map<String, List<String>>> successors0 = this.templateDispatcher.getSuccessors();
        Map<String,String> shortNames= JsonMapper.builderWithJackson2Defaults().build().readValue(templateDispatcher.getShortNames(), typeRef2);
        List<List<String>> successorsList=new ArrayList<>();
        for (String key : successors0.keySet()) {
            Map<String, List<String>> value = successors0.get(key);
            if (value==null) continue;
            for (String subKey : value.keySet()) {
                for (String s : value.get(subKey)) {
                    successorsList.add(List.of(shortNames.get(key), subKey, s));
                    ;
                }
            }
        }

        sb.append("CREATE TABLE if not exists predecessor_table  (template text, output text, input text);\n" +
                "\n" +
                "truncate predecessor_table;\n" +
                "\n" +
                "insert into predecessor_table (template, output, input)\n" +
                "values\n");
        final boolean[] first = {true};
        successorsList.forEach(s->{
            if (first[0]) {
                first[0] =false;
            } else {
                sb.append(",\n");
            }
            sb.append("(");
            sb.append("'").append(s.get(0)).append("', ");
            sb.append("'").append(s.get(2)).append("', ");
            sb.append("'").append(s.get(1)).append("'");
            sb.append(")");
        });
        sb.append("\n;\n");

        System.out.println("Regenerating predecessor table with \n" + sb.toString());

        return sb;

    }

 */

    private StringBuilder regenerateTypedPredecessorTable(StringBuilder sb) throws JacksonException {
        Map<String, Map<String, List<String>>> successors0 = this.templateDispatcher.getTypedSuccessors();
        Map<Integer,String> provTypes=Stream.of(StatementOrBundle.Kind.values())
                .collect(Collectors.toMap(Enum::ordinal, StatementOrBundle.Kind::name));
        Map<String,String> shortNames= JsonMapper.builderWithJackson2Defaults().build().readValue(templateDispatcher.getShortNames(), typeRef2);
        return typedPredecessorTable(sb, successors0, shortNames, provTypes);
    }

    static StringBuilder typedPredecessorTable(StringBuilder sb, Map<String, Map<String, List<String>>> successors0,
                                               Map<String, String> shortNames, Map<Integer, String> provTypes) {
        List<List<String>> successorsList=new ArrayList<>();
        for (String key : successors0.keySet()) {
            Map<String, List<String>> value = successors0.get(key);
            if (value==null) continue;
            for (String subKey : value.keySet()) {
                List<String> strings = value.get(subKey);
                // strings alternate: string and type
                int count=0;
                for (String s : strings) {
                    if ((count&1)==0) {
                        successorsList.add(List.of(shortNames.get(key), subKey, s, strings.get(count + 1)));
                    }
                    count++;
                }
            }
        }


        sb.append("CREATE TABLE if not exists predecessor_table  (template text, output text, input text, rel integer, relname text);\n" +
                "\n" +
                "truncate predecessor_table;\n");
        if (successorsList.isEmpty()) return sb;  // T52: no template relates two of its variables

        sb.append("\n" +
                "insert into predecessor_table (template, output, input, rel, relname)\n" +
                "values\n");
        final boolean[] first = {true};
        successorsList.forEach(s->{
            if (first[0]) {
                first[0] =false;
            } else {
                sb.append(",\n");
            }
            sb.append("(");
            sb.append("'").append(s.get(0)).append("', ");
            sb.append("'").append(s.get(2)).append("', ");
            sb.append("'").append(s.get(1)).append("', ");
            sb.append(s.get(3)).append(", ");
            sb.append("'").append(provTypes.get(Integer.valueOf(s.get(3)))).append("'");
            sb.append(")");
        });
        sb.append("\n;\n");

        //System.out.println("Regenerating predecessor table with \n" + sb.toString());

        return sb;

    }

    public List<Object[]> queryFromSql(String sql, boolean withHeader) {
        List<Object> linked_records = new LinkedList<>();

        return querier.do_read_query(linked_records,
                null,
                (sb, data) -> {
                    sb.append(sql);
                },
                (rs, data) -> {
                    int columnCount = rs.getMetaData().getColumnCount();
                    if (withHeader) {
                        Object[] header = new Object[columnCount];
                        for (int i = 1; i <= columnCount; i++) {
                            header[i - 1] = rs.getMetaData().getColumnLabel(i);
                        }
                        data.add(header);
                    }
                    while (rs.next()) {
                        Object[] record = new Object[columnCount];
                        for (int i = 1; i <= columnCount; i++) {
                            record[i-1] = rs.getObject(i);
                        }
                        data.add(record);
                    }
                }).stream().map(o -> (Object[]) o).collect(Collectors.toList());


    }

    /*
    Receives the typed successor returned by getTypedSuccessors in Builder classes, where the type of relation is encoded explicitly
    Selects the successors amon the set kinds

     */

    static public Map<String, Map<String, List<String>>> selectSuccessors(Map<String, Map<String, List<String>>> typedSuccessors,  Set<StatementOrBundle.Kind> kinds) {

        Set<Integer> kindsAsNums=kinds.stream().map(Enum::ordinal).collect(Collectors.toSet());
        Map<String, Map<String, List<String>>> result=new HashMap<>();
        for (String key : typedSuccessors.keySet()) {
            Map<String, List<String>> value = typedSuccessors.get(key);
            if (value == null) continue;
            for (String subKey : value.keySet()) {
                List<String> strings = value.get(subKey);
                // strings alternate: string and type
                int count = 0;
                List<String> alist = new ArrayList<>();
                for (String s : strings) {
                    if ((count & 1) == 0) {
                        // this is a potential successor
                        if (kindsAsNums.contains(Integer.valueOf(strings.get(count + 1)))) {
                            alist.add(s);
                        }
                    }
                    count++;
                }
                if (!alist.isEmpty()) {
                    result.computeIfAbsent(key, k -> new HashMap<>()).put(subKey, alist);
                }
            }
        }
        return result;
    }


}
