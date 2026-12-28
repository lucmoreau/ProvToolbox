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

