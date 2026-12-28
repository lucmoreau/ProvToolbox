-- :column default id
-- The tables that have a column of a given name: a parameter with a default
select table_name as relation from information_schema.columns
where table_schema = 'public' and column_name = :column
order by table_name
