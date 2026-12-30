-- 退税管理一级菜单及页面菜单
DELETE FROM system_menu WHERE id BETWEEN 30400 AND 30409;
INSERT INTO system_menu (id, name, permission, type, sort, parent_id, path, icon, component, component_name, status, visible, keep_alive, always_show, creator, updater) VALUES
(30400, '退税管理', 'tax-refund:query', 1, 405, 0, '/tax-refund', 'ep:money', '', '', 0, 1, 1, 1, '1', '1'),
(30401, '退税工作台', 'tax-refund:query', 2, 1, 30400, 'workbench', 'ep:data-board', 'taxrefund/workbench/index', '', 0, 1, 1, 1, '1', '1'),
(30402, '报关单管理', 'tax-refund:query', 2, 2, 30400, 'declaration', 'ep:document', 'taxrefund/declaration/index', '', 0, 1, 1, 1, '1', '1'),
(30403, '单证清单任务', 'tax-refund:query', 2, 3, 30400, 'checklist', 'ep:list', 'taxrefund/checklist/index', '', 0, 1, 1, 1, '1', '1'),
(30404, '装运确认比对', 'tax-refund:query', 2, 4, 30400, 'shipping', 'ep:box', 'taxrefund/shipping/index', '', 0, 1, 1, 1, '1', '1'),
(30405, '费用发票合规', 'tax-refund:query', 2, 5, 30400, 'expense', 'ep:tickets', 'taxrefund/expense/index', '', 0, 1, 1, 1, '1', '1'),
(30406, '退税申报', 'tax-refund:query', 2, 6, 30400, 'refund', 'ep:coin', 'taxrefund/refund/index', '', 0, 1, 1, 1, '1', '1'),
(30407, '一票一档', 'tax-refund:query', 2, 7, 30400, 'archive', 'ep:folder', 'taxrefund/archive/index', '', 0, 1, 1, 1, '1', '1'),
(30408, 'SLA违约追溯', 'tax-refund:query', 2, 8, 30400, 'sla', 'ep:warning', 'taxrefund/sla/index', '', 0, 1, 1, 1, '1', '1'),
(30409, '基础配置', 'tax-refund:query', 2, 9, 30400, 'base', 'ep:setting', 'taxrefund/base/index', '', 0, 1, 1, 1, '1', '1');
