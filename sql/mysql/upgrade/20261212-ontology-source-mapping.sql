-- ============================================================
-- 本体：记录对象类型 / 属性与数据库表字段的来源映射
--
-- 背景：实例数据要支持「下拉选择数据库中的值」与「按真实字段 AI 造数」，
--      必须先知道这个对象类型来自哪张表、这个属性来自哪个字段。
--      首版反向建模只在内存里用 code 承载表名/字段名，没有落库，
--      一旦用户改编码就彻底丢失映射，因此补两个显式列。
--
-- 执行：mysql -uroot -p ruoyi-vue-pro-jdk17 < 20261212-ontology-source-mapping.sql
-- 幂等：重复执行时 ADD COLUMN 会返回 1060，脚本可安全重跑。
-- ============================================================

ALTER TABLE `ai1_ontology_object_type`
    ADD COLUMN `source_table` varchar(128) NULL COMMENT '来源表名（反向建模时记录，用于取选项与造数）' AFTER `primary_property_code`;

ALTER TABLE `ai1_ontology_property`
    ADD COLUMN `source_column` varchar(128) NULL COMMENT '来源字段名（反向建模时记录）' AFTER `code`;

-- 存量回填：反向建模时对象类型编码就是表名，属性编码就是字段名。
-- 手工建的本体（customer / contract 之类）在库里找不到同名表，自然保持 NULL。
UPDATE `ai1_ontology_object_type` t
    JOIN information_schema.TABLES x
    ON x.TABLE_SCHEMA = DATABASE() AND x.TABLE_NAME = t.`code`
SET t.`source_table` = t.`code`
WHERE t.`source_table` IS NULL;

UPDATE `ai1_ontology_property` p
    JOIN `ai1_ontology_object_type` t ON t.id = p.object_type_id
    JOIN information_schema.COLUMNS c
    ON c.TABLE_SCHEMA = DATABASE() AND c.TABLE_NAME = t.`source_table` AND c.COLUMN_NAME = p.`code`
SET p.`source_column` = p.`code`
WHERE p.`source_column` IS NULL
  AND t.`source_table` IS NOT NULL;
