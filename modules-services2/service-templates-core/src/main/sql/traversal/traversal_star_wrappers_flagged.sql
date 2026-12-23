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

