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

