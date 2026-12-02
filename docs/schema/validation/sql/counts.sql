\pset footer off
SELECT c.relname AS "table", (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from mdm.%I', c.relname), false, true, '')))[1]::text::int AS rows
FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'mdm' AND c.relkind = 'r' ORDER BY 1;
SELECT 'tables' AS object, count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname='mdm' AND c.relkind='r'
UNION ALL SELECT 'indexes', count(*) FROM pg_indexes WHERE schemaname='mdm'
UNION ALL SELECT 'constraints (pk, fk, unique, check)', count(*) FROM pg_constraint k JOIN pg_namespace n ON n.oid = k.connamespace WHERE n.nspname='mdm' AND k.contype IN ('p','f','u','c')
UNION ALL SELECT 'views', count(*) FROM pg_views WHERE schemaname='mdm';
SELECT kind, lifecycle, source_format, count(*) FROM mdm.document GROUP BY 1,2,3 ORDER BY 1,2,3;
