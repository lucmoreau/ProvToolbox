-- :id default 1
-- :template default none
-- :property default none
-- :depth default 100
-- The records an output of a record depends on, by the service's recursive backward traversal (any catalogue): each
-- record once, the record itself included, within the given depth
select template, id from (
    select in_template as template, in_id as id
      from backwardtraversal_star(cast(:id as integer), cast(:template as text), cast(:property as text), null, cast(:depth as integer))
    union
    select out_template, out_id
      from backwardtraversal_star(cast(:id as integer), cast(:template as text), cast(:property as text), null, cast(:depth as integer))
) reached
order by template, id
