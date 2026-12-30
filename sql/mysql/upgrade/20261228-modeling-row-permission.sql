-- 可视化建模资源权限：表级权限支持行级过滤条件
-- row_filter 存储 JSON：{"logic":"AND|OR","conditions":[{"field":"列名","op":"=","value":"值或变量"}]}
ALTER TABLE ai1_modeling_perm
  ADD COLUMN row_filter text NULL COMMENT '行级过滤条件 JSON：{logic:AND|OR, conditions:[{field,op,value}]}' AFTER resource_name;
