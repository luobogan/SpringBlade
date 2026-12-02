-- =============================================================================
-- 浏览按钮类型 ID 重编号（旧 ID -> 1..48，按当前前端展示顺序）
--
-- 重要：
--   1. 本脚本只做数据库迁移，不自动执行；执行前必须同步修改前后端类型常量。
--   2. 采用“旧ID -> 负数临时ID -> 新ID”两阶段更新，避免新旧 ID 重叠导致覆盖。
--   3. 需要更新：workflow_billfield.fieldtype/browtype、mode_browser.id、
--      workflow_browserurl.id、form_layout.layout_json 中的类型编号。
-- =============================================================================

USE blade;

DROP TABLE IF EXISTS tmp_browser_type_id_map;
CREATE TABLE tmp_browser_type_id_map (
  old_id INT NOT NULL PRIMARY KEY,
  new_id INT NOT NULL UNIQUE,
  type_name VARCHAR(64) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO tmp_browser_type_id_map (old_id, new_id, type_name) VALUES
 (1,1,'人力资源'),(161,2,'多人力资源'),(162,3,'应聘人'),(163,4,'多角色'),
 (165,5,'人力资源条件'),(166,6,'角色人员'),(167,7,'分权单人力资源'),(168,8,'分权多人力资源'),
 (2,9,'部门'),(17,10,'多部门'),(18,11,'分部'),(19,12,'分权单部门'),
 (20,13,'分权多部门'),(21,14,'分权单分部'),(22,15,'分权多分部'),(23,16,'多分部'),
 (25,17,'办公地点'),(3,18,'角色'),(4,19,'岗位'),(8,20,'项目'),
 (16,21,'相关客户'),(24,22,'文档'),(26,23,'多文档'),(30,24,'流程'),
 (31,25,'多流程'),(32,26,'归档流程'),(57,27,'附件'),(7,28,'资产'),
 (58,29,'城市'),(98,30,'日期'),(99,31,'时间'),(100,32,'省份'),
 (101,33,'币种'),(102,34,'城市'),(103,35,'区县'),(104,36,'年份'),
 (105,37,'语言'),(106,38,'省市区联动'),(164,39,'自定义浏览按钮'),(256,40,'自定义树形单选'),
 (257,41,'自定义树形多选'),(258,42,'收发文单位'),(259,43,'多收发文单位'),(260,44,'秘密等级'),
 (261,45,'紧急程度'),(262,46,'公文种类'),(263,47,'主题分类'),(264,48,'发文字号');

-- 执行前检查：应为 48 条，且 new_id 从 1 到 48 连续
SELECT COUNT(*) AS mapping_count, MIN(new_id) AS min_new_id, MAX(new_id) AS max_new_id
FROM tmp_browser_type_id_map;

DROP TABLE IF EXISTS tmp_browser_type_json_keys;
CREATE TABLE tmp_browser_type_json_keys (k VARCHAR(32) NOT NULL PRIMARY KEY) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO tmp_browser_type_json_keys (k) VALUES
 ('fieldType'),('fieldTypeNum'),('browType'),('browserType'),('typeId');

DELIMITER $$

DROP PROCEDURE IF EXISTS blade_remap_layout_json$$
CREATE PROCEDURE blade_remap_layout_json()
BEGIN
  DECLARE v_old INT;
  DECLARE v_new INT;
  DECLARE v_key VARCHAR(32);
  DECLARE done INT DEFAULT 0;
  DECLARE cur CURSOR FOR
    SELECT m.old_id, m.new_id, k.k
    FROM tmp_browser_type_id_map m CROSS JOIN tmp_browser_type_json_keys k;
  DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;

  -- 阶段一：旧值 -> 负数临时值（数字与字符串两种 JSON 写法）
  OPEN cur;
  read_neg: LOOP
    FETCH cur INTO v_old, v_new, v_key;
    IF done THEN LEAVE read_neg; END IF;
    SET @sql = CONCAT('UPDATE form_layout SET layout_json = REPLACE(layout_json, ',
      QUOTE(CONCAT('"', v_key, '":', v_old)), ', ', QUOTE(CONCAT('"', v_key, '":-', v_new)), ')');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    SET @sql = CONCAT('UPDATE form_layout SET layout_json = REPLACE(layout_json, ',
      QUOTE(CONCAT('"', v_key, '":"', v_old, '"')), ', ', QUOTE(CONCAT('"', v_key, '":-', v_new)), ')');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
  END LOOP;
  CLOSE cur;

  -- 阶段二：负数临时值 -> 新值
  SET done = 0;
  OPEN cur;
  read_pos: LOOP
    FETCH cur INTO v_old, v_new, v_key;
    IF done THEN LEAVE read_pos; END IF;
    SET @sql = CONCAT('UPDATE form_layout SET layout_json = REPLACE(layout_json, ',
      QUOTE(CONCAT('"', v_key, '":-', v_new)), ', ', QUOTE(CONCAT('"', v_key, '":', v_new)), ')');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
  END LOOP;
  CLOSE cur;
END$$

DELIMITER ;

START TRANSACTION;

-- 1) 字段定义：fieldtype / browtype（仅浏览按钮字段 htmltype=3）
UPDATE workflow_billfield f JOIN tmp_browser_type_id_map m ON f.fieldtype = m.old_id
SET f.fieldtype = -m.new_id
WHERE f.fieldhtmltype = 3;

UPDATE workflow_billfield f JOIN tmp_browser_type_id_map m ON f.browtype = m.old_id
SET f.browtype = -m.new_id
WHERE f.fieldhtmltype = 3;

UPDATE workflow_billfield SET fieldtype = -fieldtype WHERE fieldtype < 0;
UPDATE workflow_billfield SET browtype = -browtype WHERE browtype < 0;

-- 2) 浏览框配置主键
UPDATE mode_browser b JOIN tmp_browser_type_id_map m ON b.id = m.old_id
SET b.id = -m.new_id;
UPDATE mode_browser SET id = -id WHERE id < 0;

UPDATE workflow_browserurl b JOIN tmp_browser_type_id_map m ON b.id = m.old_id
SET b.id = -m.new_id;
UPDATE workflow_browserurl SET id = -id WHERE id < 0;

-- 3) 布局 JSON 中的类型编号
CALL blade_remap_layout_json();

COMMIT;

-- 执行后检查
SELECT 'workflow_billfield' AS tbl, COUNT(*) AS rows_left
FROM workflow_billfield f LEFT JOIN tmp_browser_type_id_map m ON f.fieldtype = m.old_id
WHERE f.fieldhtmltype = 3 AND m.old_id IS NULL;
SELECT 'mode_browser' AS tbl, COUNT(*) AS rows_left
FROM mode_browser b LEFT JOIN tmp_browser_type_id_map m ON b.id = m.old_id
WHERE m.old_id IS NULL;
SELECT 'workflow_browserurl' AS tbl, COUNT(*) AS rows_left
FROM workflow_browserurl b LEFT JOIN tmp_browser_type_id_map m ON b.id = m.old_id
WHERE m.old_id IS NULL;

DROP PROCEDURE IF EXISTS blade_remap_layout_json;
DROP TABLE IF EXISTS tmp_browser_type_json_keys;
DROP TABLE IF EXISTS tmp_browser_type_id_map;
