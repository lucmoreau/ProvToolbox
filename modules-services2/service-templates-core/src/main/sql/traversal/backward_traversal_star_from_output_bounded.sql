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

