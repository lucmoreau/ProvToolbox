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

