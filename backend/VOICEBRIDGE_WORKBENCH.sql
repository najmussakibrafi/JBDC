-- Open this file in MySQL Workbench and click Execute (⚡) to inspect all live VOICEBRIDGE data!
USE voicebridge;

SHOW TABLES;

SELECT * FROM user_profiles;
SELECT * FROM custom_phrases WHERE is_deleted = 0 ORDER BY created_at DESC;
SELECT * FROM favorites WHERE is_deleted = 0 ORDER BY updated_at DESC;
SELECT device_id, label, sentence, source, FROM_UNIXTIME(spoken_at / 1000) AS spoken_time
FROM speech_history
ORDER BY spoken_at DESC
LIMIT 50;
