-- The tables of the service's database, with their number of rows (any catalogue): the Querier's table and bar chart
select c.relname as relation, c.reltuples::bigint as estimate,
       (xpath('/row/n/text()', query_to_xml('select count(*) as n from ' || quote_ident(c.relname), false, true, '')))[1]::text::int as records
from pg_class c join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public' and c.relkind = 'r'
order by c.relname
