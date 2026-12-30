-- ============ 退税管理：基础配置初始化数据 ============
DELETE FROM tr_checklist_template;
DELETE FROM tr_sla_rule;
DELETE FROM tr_work_calendar;
DELETE FROM tr_invoice_rule;
DELETE FROM tr_doc_rule;
DELETE FROM tr_post_duty;
DELETE FROM tr_filing_material;
DELETE FROM tr_ic_card;

-- 文件命名 / 留存规则
INSERT INTO tr_doc_rule (rule_type, rule_name, doc_category, pattern, regex, retention_years, basis, enabled, remark) VALUES
('NAME', '一票一档文件命名规则', 'ALL', '{declarationNo}-{salesperson}-{country}-{customerName}-{date}', NULL, NULL, '归档制度：报关单号+业务员+国家+客户+日期，例：010120260001-张三-美国-ACME-20261225', 1, '未通过命名校验的文件将在归档验收时拦截'),
('RETENTION', '备案单证留存（默认 5 年）', 'ALL', NULL, NULL, 5, '备案单证自申报之日起留存 5 年，每年政策复核', 1, '文档口径 5 年，原方案 10 年，可通过规则调整'),
('RETENTION', '退税申报资料留存（10 年）', 'REFUND', NULL, NULL, 10, '退税申报资料留存 10 年备查', 1, '申报表、申报回执等');

-- 费用发票开票合规规则
INSERT INTO tr_invoice_rule (rule_name, expense_type, invoice_types, tax_rates, tax_free, require_declaration_no, require_bl_no, require_transport_info, require_split, remark_regex, enabled, remark) VALUES
('内陆运输费（拖车费）', 'INLAND_TRUCK', 'SPECIAL,GENERAL', '9,3,1', 0, 0, 0, 1, 0, NULL, 1, '运输发票税点 9/3/1，备注需含运输工具、起运地、目的地、运输物品'),
('海/空运费（国际段）', 'SEA_AIR_FREIGHT', 'TAX_FREE_AGENT', 'FREE', 1, 0, 1, 0, 0, NULL, 1, '国际段免税发票，备注需含提运单号'),
('国内段港杂费', 'DOMESTIC_PORT', 'SPECIAL,GENERAL', '6,1', 0, 0, 0, 0, 0, NULL, 1, '国内段港杂费为应税项目，不得并入免税国际货代票'),
('国际段货代费', 'INTL_FREIGHT', 'TAX_FREE_AGENT', 'FREE', 1, 1, 1, 0, 1, NULL, 1, '免税国际货代发票，备注需含报关单号/提运单号，并分列国际段与国内段金额'),
('报关费', 'CUSTOMS_FEE', 'SPECIAL,GENERAL', '6,1', 0, 0, 0, 0, 0, NULL, 1, '报关费应取得有税率发票'),
('代理报关服务费', 'AGENT_FEE', 'SPECIAL,GENERAL', '6,1', 0, 1, 0, 0, 0, NULL, 1, '需与委托报关协议对应，备注含报关单号'),
('其他杂费', 'OTHER', 'SPECIAL,GENERAL', '6,1,3,9', 0, 0, 0, 0, 0, NULL, 1, '其他杂费需附对账单与付款凭证');

-- 单证清单模板（一般贸易 0110，8 节点）
INSERT INTO tr_checklist_template (template_code, template_name, supervision_mode, item_code, item_name, doc_category, required_type, condition_expr, dept_name, post_name, anchor_event, limit_type, limit_value, sla_desc, sort, enabled, remark) VALUES
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N1-01', '外销合同（中英文版）', 'CONTRACT', 'REQUIRED', NULL, '业务部', '业务员', 'CONTRACT', 'WORKDAY', 3, '合同签订后 3 个工作日内提交外销合同中英文版', 1, 1, 'N1 合同与订单'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N1-02', '商业发票 / 装箱单 / PI', 'CONTRACT', 'REQUIRED', NULL, '业务部', '业务员', 'CONTRACT', 'WORKDAY', 3, '以装运确认单为源，同源出具商业发票、装箱单、PI 并做汇率复核', 2, 1, 'N1 合同与订单'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N2-01', '进项增值税专用发票', 'INPUT_INVOICE', 'REQUIRED', NULL, '采购部', '采购跟单', 'FACTORY_INVOICE', 'WORKDAY', 3, '工厂开票后 3 个工作日内交票并勾选认证；每月 25 日核对当月齐套', 3, 1, 'N2 进项发票'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N2-02', '采购合同（盖章版）', 'INPUT_INVOICE', 'REQUIRED', NULL, '采购部', '采购跟单', 'CONTRACT', 'WORKDAY', 5, '采购合同盖章后随单提交', 4, 1, 'N2 进项发票'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N2-03', '装柜照片及装柜清单', 'OTHER', 'REQUIRED', NULL, '采购部', '采购跟单', 'VESSEL', 'WORKDAY', 2, '装柜后 2 个工作日内提交装柜照片与装柜清单（信息一致性基准）', 5, 1, '对应装运数据确认单'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N3-01', '报关单、放行条、委托报关协议', 'CUSTOMS', 'REQUIRED', NULL, '船务部', '单证岗', 'RELEASE', 'WORKDAY', 7, '放行后 7 个工作日内提交报关单、放行条、委托报关协议', 6, 1, 'N3 报关与运输（关键齐套节点）'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N3-02', '一达通代理证', 'CUSTOMS', 'CONDITIONAL', 'agentFlag=true', '船务部', '单证岗', 'VESSEL', 'NATURAL_DAY', 30, '开船后 1 周至 1 个月内提交代理证', 7, 1, '仅一达通/平台代理业务适用'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N3-03', '运输单据及费用账单', 'TRANSPORT', 'REQUIRED', NULL, '船务部', '单证岗', 'VESSEL', 'WORKDAY', 5, '提单签发或电放后 5 个工作日内提交运输单据及费用账单', 8, 1, 'N3 报关与运输'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N3-04', '月结费用发票及付款凭证', 'TRANSPORT', 'OPTIONAL', NULL, '船务部', '单证岗', 'VESSEL', 'NATURAL_DAY', 30, '月结账单、发票和付款凭证于费用结清后 3 个工作日内提交', 9, 1, '月结费用适用'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N4-01', '涉外收入申报单 / 银行回单 / 结汇水单', 'RECEIPT', 'REQUIRED', NULL, '财务部', '退税会计', 'RECEIPT', 'WORKDAY', 2, '收汇到账后 2 个工作日内登记收汇资料', 10, 1, 'N4 收汇登记'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N5-01', '未收汇异常说明', 'RECEIPT', 'OPTIONAL', NULL, '财务部', '退税会计', 'RECEIPT', 'NATURAL_DAY', 30, '超期 30 日内提交说明，视同收汇或提交不能收汇报告', 11, 1, 'N5 未收汇登记'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N7-01', '退税申报资料（报关单/进项票/出口发票/收汇凭证）', 'REFUND', 'REQUIRED', NULL, '财务部', '退税会计', 'RELEASE', 'WORKDAY', 15, '放行后 15 个工作日内归集退税资料，齐套校验通过后方可申报', 12, 1, 'N6 齐套核对 / N7 退税申报'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N7-02', '退税申报表及申报回执', 'REFUND', 'OPTIONAL', NULL, '财务部', '退税会计', 'DECLARE', 'WORKDAY', 1, '申报完成后 1 个工作日内上传申报表及回执', 13, 1, 'N7 退税申报'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N8-01', '归档资料包（电子主档 + 电子副本 + 纸质原件）', 'ARCHIVE', 'REQUIRED', NULL, '财务部', '退税会计', 'DECLARE', 'WORKDAY', 5, '申报完成后 5 个工作日内完成归档（电子两份 + 纸质原件），按命名规则归档', 14, 1, 'N8 归档备查'),
('GBT0110', '一般贸易 0110 单证清单', '0110', 'N3-05', '费用发票合规凭证（拖车/海运/港杂/报关/代理）', 'OTHER', 'OPTIONAL', NULL, '船务部', '单证岗', 'VESSEL', 'WORKDAY', 10, '提单签发后 10 个工作日内提交合规费用发票及付款凭证', 15, 1, '费用发票合规检查');

-- SLA 时限规则库（与模板 SLA 对应，供参考和超期升级配置）
INSERT INTO tr_sla_rule (rule_code, rule_name, anchor_event, dept_name, post_name, limit_type, limit_value, month_day, escalate_to, enabled, remark) VALUES
('SLA-N1-01', '外销合同/发票出具', 'CONTRACT', '业务部', '业务员', 'WORKDAY', 3, NULL, '业务部负责人', 1, '出货前完成'),
('SLA-N2-01', '进项发票提交并勾选', 'FACTORY_INVOICE', '采购部', '采购跟单', 'WORKDAY', 3, NULL, '采购部负责人', 1, '每月 25 日核对当月进项票齐套'),
('SLA-N3-01', '报关单/放行条/委托书提交', 'RELEASE', '船务部', '单证岗', 'WORKDAY', 7, NULL, '船务部负责人', 1, '放行后 7 个工作日内'),
('SLA-N3-02', '一达通代理证提交', 'VESSEL', '船务部', '单证岗', 'NATURAL_DAY', 30, NULL, '船务部负责人', 1, '开船后 1 周至 1 个月'),
('SLA-N3-03', '运输单据及费用账单提交', 'VESSEL', '船务部', '单证岗', 'WORKDAY', 5, NULL, '船务部负责人', 1, '提单签发或电放后 5 个工作日'),
('SLA-N4-01', '收汇登记', 'RECEIPT', '财务部', '退税会计', 'WORKDAY', 2, NULL, '财务经理', 1, '到账后 2 个工作日'),
('SLA-N6-01', '每月齐套核对', 'MONTH_5', '财务部', '退税会计', 'MONTH_DAY', 5, 5, '财务经理', 1, '每月 5 日出齐套台账，缺料 3 个工作日补齐'),
('SLA-N8-01', '归档备查', 'DECLARE', '财务部', '退税会计', 'WORKDAY', 5, NULL, '财务经理', 1, '申报完成后 5 个工作日');

-- 岗位责任映射
INSERT INTO tr_post_duty (dept_code, dept_name, post_code, post_name, user_name, duty_scope, effective_from, enabled, remark) VALUES
('BUSINESS', '业务部', 'SALES', '业务员', '业务部业务员', 'CONTRACT', '2026-01-01', 1, '负责外销合同、商业发票、装箱单/PI'),
('PURCHASE', '采购部', 'BUYER', '采购跟单', '采购部跟单采购', 'INPUT_INVOICE,OTHER', '2026-01-01', 1, '负责进项发票、采购合同、装柜照片与清单'),
('SHIPPING', '船务部', 'DOC', '单证岗', '船务单证岗', 'CUSTOMS,TRANSPORT', '2026-01-01', 1, '负责报关、放行、运输单据及费用发票'),
('FINANCE', '财务部', 'TAX', '退税会计', '财务部退税会计', 'RECEIPT,REFUND,ARCHIVE', '2026-01-01', 1, '负责收汇登记、齐套核对、退税申报与归档'),
('FINANCE', '财务部', 'FIN_MGR', '财务经理', '财务部经理', 'ALL', '2026-01-01', 1, '负责复核、季度抽查与考核通报');

-- 工作日历（示例：法定节假日与调休补班，可在页面维护）
INSERT INTO tr_work_calendar (cal_date, day_type, remark) VALUES
('2026-01-01', 'HOLIDAY', '元旦'), ('2026-01-02', 'HOLIDAY', '元旦'),
('2026-02-16', 'HOLIDAY', '春节'), ('2026-02-17', 'HOLIDAY', '春节'), ('2026-02-18', 'HOLIDAY', '春节'), ('2026-02-19', 'HOLIDAY', '春节'), ('2026-02-20', 'HOLIDAY', '春节'),
('2026-04-06', 'HOLIDAY', '清明节'),
('2026-05-01', 'HOLIDAY', '劳动节'), ('2026-05-04', 'HOLIDAY', '劳动节'), ('2026-05-05', 'HOLIDAY', '劳动节'),
('2026-06-19', 'HOLIDAY', '端午节'),
('2026-09-25', 'HOLIDAY', '中秋节'),
('2026-10-01', 'HOLIDAY', '国庆节'), ('2026-10-02', 'HOLIDAY', '国庆节'), ('2026-10-05', 'HOLIDAY', '国庆节'), ('2026-10-06', 'HOLIDAY', '国庆节'), ('2026-10-07', 'HOLIDAY', '国庆节');

-- 公司级备案资料（示例）
INSERT INTO tr_filing_material (enterprise_name, material_type, material_name, doc_no, issuer, issue_date, valid_from, valid_to, review_year, review_status, reviewer, file_url, remark) VALUES
('示例外贸有限公司', 'BUSINESS_LICENSE', '营业执照（正副本）', '91320100MA1DEMO001', '市场监督管理局', '2020-05-01', '2020-05-01', '2035-12-31', '2026', 'VALID', '财务经理', NULL, '一次办齐，年度复核'),
('示例外贸有限公司', 'CUSTOMS_FILING', '海关进出口货物收发货人备案证明', 'DEMO-HE-2024-001', '海关', '2024-03-01', '2024-03-01', '2029-02-28', '2026', 'VALID', '财务经理', NULL, NULL),
('示例外贸有限公司', 'BANK_ACCOUNT', '银行开户许可证及账号报告', 'J3201DEMO0001', '开户银行', '2020-05-10', NULL, NULL, '2026', 'VALID', '财务经理', NULL, '账号报告随开户资料留存'),
('示例外贸有限公司', 'TAXPAYER_QUALIFICATION', '一般纳税人资格证明', 'TAX-DEMO-2020-01', '税务局', '2020-06-01', NULL, NULL, '2026', 'TO_REVIEW', '财务经理', NULL, '待年度复核');

-- 电子口岸 IC 卡（示例）
INSERT INTO tr_ic_card (enterprise_name, card_type, card_no, holder, valid_to, status, file_url, remark) VALUES
('示例外贸有限公司', 'LEGAL', 'IC-LEGAL-DEMO-0001', '法定代表人', '2027-06-30', 'NORMAL', NULL, '法人卡'),
('示例外贸有限公司', 'OPERATOR', 'IC-OP-DEMO-0001', '操作员', '2027-06-30', 'NORMAL', NULL, '操作员卡');

-- 初始化数据归属默认租户（tenant_id=1）
UPDATE tr_checklist_template SET tenant_id = 1 WHERE tenant_id = 0;
UPDATE tr_sla_rule SET tenant_id = 1 WHERE tenant_id = 0;
UPDATE tr_work_calendar SET tenant_id = 1 WHERE tenant_id = 0;
UPDATE tr_invoice_rule SET tenant_id = 1 WHERE tenant_id = 0;
UPDATE tr_doc_rule SET tenant_id = 1 WHERE tenant_id = 0;
UPDATE tr_post_duty SET tenant_id = 1 WHERE tenant_id = 0;
UPDATE tr_filing_material SET tenant_id = 1 WHERE tenant_id = 0;
UPDATE tr_ic_card SET tenant_id = 1 WHERE tenant_id = 0;
