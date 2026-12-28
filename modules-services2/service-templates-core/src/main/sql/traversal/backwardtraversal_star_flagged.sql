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

