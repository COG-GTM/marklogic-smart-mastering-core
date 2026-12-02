-- Tables with no sample data in the repo (notifications, audit records, merges, blocks, permissions,
-- dictionaries, managed triples) are exercised here with ONE SYNTHETIC ROW EACH, shaped after the
-- code that writes them (docs/schema/as-is/AS-IS.md section 3).  Everything is rolled back.
\set ON_ERROR_STOP on
SET search_path = mdm;
BEGIN;

INSERT INTO document (uri, kind, source_format, headers, instance, content_sha256)
VALUES ('/smoke/a.json', 'content', 'json', '{}', '{"E":{"x":1}}', repeat('0', 64)),
       ('/smoke/b.json', 'content', 'json', '{}', '{"E":{"x":2}}', repeat('0', 64)),
       ('/com.marklogic.smart-mastering/merged/0123456789abcdef0123456789abcdef.json', 'merged', 'json',
        '{"id":"0123456789abcdef0123456789abcdef"}', '{"E":{"x":1}}', repeat('0', 64));
INSERT INTO document_collection SELECT document_id, 'mdm-content' FROM document WHERE uri LIKE '/smoke/%' OR kind = 'merged';
INSERT INTO document_collection SELECT document_id, 'mdm-merged' FROM document WHERE kind = 'merged' AND uri LIKE '/com.marklogic.smart-mastering/merged/0123%';
INSERT INTO document_permission SELECT document_id, 'rest-reader', 'read' FROM document WHERE uri = '/smoke/a.json';
INSERT INTO merge (document_id, merge_id, merge_options_uri)
SELECT document_id, '0123456789abcdef0123456789abcdef', '/com.marklogic.smart-mastering/options/merging/smoke.xml' FROM document WHERE uri LIKE '/com.marklogic.smart-mastering/merged/0123%';
INSERT INTO merge_member (document_id, source_uri, source_document_id, last_merge)
SELECT m.document_id, d.uri, d.document_id, now() FROM merge m, document d WHERE d.uri LIKE '/smoke/%';
UPDATE document SET lifecycle = 'archived' WHERE uri LIKE '/smoke/%';

INSERT INTO notification (uri, threshold_label, created_at, created_by)
VALUES ('/com.marklogic.smart-mastering/matcher/notifications/0123456789abcdef0123456789abcdef.xml', 'Likely Match', now(), 'smoke-user');
INSERT INTO notification_document (notification_id, document_uri, document_id)
SELECT n.notification_id, d.uri, d.document_id FROM notification n, document d WHERE d.uri LIKE '/smoke/%';
UPDATE notification SET status = 'read';

INSERT INTO audit_record (uri, action, new_uri, activity_id, agent_user, occurred_at, prov_xml)
VALUES ('/com.marklogic.smart-mastering/auditing/merge/00000000-0000-0000-0000-000000000000.xml', 'merge',
        '/com.marklogic.smart-mastering/merged/0123456789abcdef0123456789abcdef.json',
        'http://marklogic.com/smart-mastering/auditing#merge-x-1', 'smoke-user', now(),
        '<prov:document xmlns:prov="http://www.w3.org/ns/prov#"/>');
INSERT INTO audit_previous_uri SELECT audit_id, '/smoke/a.json' FROM audit_record;
INSERT INTO audit_property_value SELECT audit_id, 0, 'e1', 'PersonSurName', 'SOURCE1', '/smoke/a.json', 'JONES', 'algorithm:standard;options:x' FROM audit_record;

INSERT INTO match_block (uri_a, uri_b) VALUES ('/smoke/a.json', '/smoke/b.json');
INSERT INTO rdf_triple (graph, subject, predicate, object, object_is_iri) VALUES ('mdm-auditing', 'urn:s', 'http://www.w3.org/ns/prov#wasDerivedFrom', 'urn:o', true);
INSERT INTO dictionary (uri) VALUES ('name-dictionary.xml');
INSERT INTO dictionary_word VALUES ('name-dictionary.xml', 'LINDSEY'), ('name-dictionary.xml', 'JONES');

-- valid rows accepted: report what was inserted
SELECT 'ACCEPTED ' || t AS smoke, n AS rows FROM (
  SELECT 'merge' t, count(*) n FROM merge UNION ALL SELECT 'merge_member', count(*) FROM merge_member
  UNION ALL SELECT 'document_permission', count(*) FROM document_permission
  UNION ALL SELECT 'notification', count(*) FROM notification WHERE created_by = 'smoke-user'
  UNION ALL SELECT 'notification_document', count(*) FROM notification_document
  UNION ALL SELECT 'audit_record', count(*) FROM audit_record UNION ALL SELECT 'audit_previous_uri', count(*) FROM audit_previous_uri
  UNION ALL SELECT 'audit_property_value', count(*) FROM audit_property_value
  UNION ALL SELECT 'match_block', count(*) FROM match_block UNION ALL SELECT 'rdf_triple', count(*) FROM rdf_triple
  UNION ALL SELECT 'dictionary', count(*) FROM dictionary UNION ALL SELECT 'dictionary_word', count(*) FROM dictionary_word
  UNION ALL SELECT 'searchable_document (archived sources hidden, merged visible)', count(*) FROM searchable_document WHERE uri LIKE '/smoke/%' OR uri LIKE '/com.marklogic.smart-mastering/merged/0123%'
) x;

-- invalid rows rejected
CREATE FUNCTION pg_temp.must_fail(label text, stmt text) RETURNS text LANGUAGE plpgsql AS $$
BEGIN
  BEGIN
    EXECUTE stmt;
  EXCEPTION WHEN check_violation OR unique_violation OR foreign_key_violation OR not_null_violation THEN
    RETURN 'REJECTED ' || label || ' (' || SQLSTATE || ')';
  END;
  RAISE EXCEPTION 'constraint did not fire: %', label;
END $$;
SELECT pg_temp.must_fail('notification.status outside read|unread', $q$UPDATE mdm.notification SET status = 'pending'$q$) AS smoke
UNION ALL SELECT pg_temp.must_fail('match_block stored in the reverse direction', $q$INSERT INTO mdm.match_block (uri_a, uri_b) VALUES ('/smoke/b.json', '/smoke/a.json')$q$)
UNION ALL SELECT pg_temp.must_fail('duplicate document uri', $q$INSERT INTO mdm.document (uri, kind, source_format, instance, content_sha256) VALUES ('/smoke/a.json', 'content', 'json', '{}', repeat('0', 64))$q$)
UNION ALL SELECT pg_temp.must_fail('document.kind outside content|merged', $q$INSERT INTO mdm.document (uri, kind, source_format, instance, content_sha256) VALUES ('/smoke/c', 'notification', 'json', '{}', repeat('0', 64))$q$)
UNION ALL SELECT pg_temp.must_fail('xml document without source_xml', $q$INSERT INTO mdm.document (uri, kind, source_format, instance, content_sha256) VALUES ('/smoke/d', 'content', 'xml', '{}', repeat('0', 64))$q$)
UNION ALL SELECT pg_temp.must_fail('instance that is not a JSON object', $q$INSERT INTO mdm.document (uri, kind, source_format, instance, content_sha256) VALUES ('/smoke/e', 'content', 'json', '[]', repeat('0', 64))$q$)
UNION ALL SELECT pg_temp.must_fail('audit action outside merge|rollback|update', $q$UPDATE mdm.audit_record SET action = 'delete'$q$)
UNION ALL SELECT pg_temp.must_fail('permission capability outside the MarkLogic set', $q$INSERT INTO mdm.document_permission SELECT document_id, 'r', 'write' FROM mdm.document LIMIT 1$q$)
UNION ALL SELECT pg_temp.must_fail('merge member of a missing merge', $q$INSERT INTO mdm.merge_member (document_id, source_uri) VALUES (-1, '/x')$q$);

ROLLBACK;
