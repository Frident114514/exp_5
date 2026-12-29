SELECT VERSION() AS mysql_version;
SELECT COUNT(*) AS applied_migrations, MAX(installed_rank) AS latest_rank
FROM flyway_schema_history WHERE success=1;
SELECT admin_id, action, target_type, target_id, COUNT(*) AS row_count
FROM admin_operation_logs
GROUP BY admin_id,action,target_type,target_id
ORDER BY action,target_id;
SELECT id,role,status,token_version FROM users WHERE id IN (1,2) ORDER BY id;
SELECT id,status,author_id FROM posts WHERE id IN (1,2,3) ORDER BY id;
SELECT type,status,COUNT(*) AS reviewed_count, MIN(reviewed_by) AS reviewer
FROM campus_entities GROUP BY type,status ORDER BY type,status;
SELECT id,review_reason FROM campus_entities WHERE id=12;
