/*
 * 芋道扩展：UReport2 新建报表 - 数据源面板选择「数据管理」的数据源
 *
 * 设计器右侧「数据源」页签第一个图标（ureport-database）原本弹出手工填写 JDBC 的对话框，
 * 这里在捕获阶段拦截点击，改为从 /ureport/ontologyDatasource 拉取「数据管理」中启用状态的
 * JDBC 配置；选中后复用设计器自带的「添加内置数据源」流程（ureport-shareconnection 按钮 +
 * 内置数据源列表中的选择链接），把该配置以 buildin 数据源加入当前报表。
 *
 * 这样密码不出后端，报表设计与运行时的数据集 SQL 都由后端按配置建立连接。
 */
(function (window, document, $) {
    'use strict';

    var LIST_URL = window._server + '/ontologyDatasource';
    var MODAL_ID = 'ureport-ontology-datasource-modal';
    var passThrough = false; // 放行一次原生「手工填写 JDBC」对话框

    function esc(s) {
        return String(s === undefined || s === null ? '' : s)
            .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function modal() {
        var el = document.getElementById(MODAL_ID);
        if (el) {
            return $(el);
        }
        var html = '<div class="modal fade" id="' + MODAL_ID + '" role="dialog" aria-hidden="true" style="z-index:10000">' +
            '<div class="modal-dialog"><div class="modal-content">' +
            '<div class="modal-header"><button type="button" class="close" data-dismiss="modal" aria-hidden="true">&times;</button>' +
            '<h4 class="modal-title">选择数据管理数据源</h4></div>' +
            '<div class="modal-body">' +
            '<p style="color:#6b7280;margin:0 0 10px">数据源来自「本体管理 → 数据管理」，选择后将作为内置数据源加入当前报表，无需填写账号密码。</p>' +
            '<select class="form-control" id="ureport-ontology-ds-select"></select>' +
            '<p class="ureport-ontology-ds-tip" style="color:#b45309;margin:10px 0 0;display:none"></p>' +
            '</div>' +
            '<div class="modal-footer">' +
            '<a href="###" class="pull-left ureport-ontology-ds-manual" style="margin-top:8px">改用手工填写 JDBC 连接</a>' +
            '<button type="button" class="btn btn-default" data-dismiss="modal">取消</button>' +
            '<button type="button" class="btn btn-primary ureport-ontology-ds-ok">确定</button>' +
            '</div></div></div></div>';
        $('body').append(html);
        return $('#' + MODAL_ID);
    }

    function tip(text) {
        var box = modal().find('.ureport-ontology-ds-tip');
        if (!text) {
            box.hide().text('');
        } else {
            box.text(text).show();
        }
    }

    /** 模拟点击「添加内置数据源」，并选中指定名称的连接 */
    function addBuildin(name) {
        var $btn = $('button').filter(function () {
            return $(this).find('i.ureport-shareconnection').length > 0;
        }).first();
        if (!$btn.length) {
            tip('未找到内置数据源入口，请刷新设计器后重试');
            return;
        }
        $btn.trigger('click');
        var attempts = 0;
        (function pick() {
            var $row = $('.modal:visible tbody tr').filter(function () {
                return $(this).find('td').first().text().trim() === name;
            });
            if ($row.length) {
                $row.find('a').first().trigger('click');
                modal().modal('hide');
                return;
            }
            if (++attempts < 40) {
                window.setTimeout(pick, 100);
            } else {
                tip('内置数据源列表中未找到「' + name + '」，请刷新设计器后重试');
            }
        })();
    }

    function openPicker($sourceBtn) {
        var $modal = modal();
        tip('');
        var $select = $modal.find('#ureport-ontology-ds-select');
        $select.empty().append('<option value="">加载中…</option>');
        $modal.find('.ureport-ontology-ds-ok').off('click').on('click', function () {
            var name = $select.val();
            if (!name) {
                tip('请先选择一个数据源');
                return;
            }
            addBuildin(name);
        });
        $modal.find('.ureport-ontology-ds-manual').off('click').on('click', function (e) {
            e.preventDefault();
            $modal.modal('hide');
            passThrough = true;
            window.setTimeout(function () {
                $sourceBtn.trigger('click');
                passThrough = false;
            }, 250);
        });
        $modal.modal('show');
        $.ajax({
            url: LIST_URL,
            type: 'GET',
            dataType: 'json',
            success: function (rows) {
                $select.empty();
                if (!rows || !rows.length) {
                    $select.append('<option value="">暂无可用的数据管理数据源</option>');
                    tip('请先在「本体管理 → 数据管理」中新增并测试通过一条 JDBC 连接。');
                    return;
                }
                for (var i = 0; i < rows.length; i++) {
                    var label = rows[i].label + ' · ' + (rows[i].dbTypeName || rows[i].code || '');
                    $select.append('<option value="' + esc(rows[i].name) + '">' + esc(label) + '</option>');
                }
            },
            error: function (xhr) {
                $select.empty().append('<option value="">加载失败</option>');
                tip('数据源列表加载失败：' + ((xhr && xhr.responseText) || '请检查权限与服务状态'));
            }
        });
    }

    document.addEventListener('click', function (e) {
        if (passThrough) {
            return; // 用户主动选择「手工填写 JDBC」时放行
        }
        var node = e.target;
        var btn = null;
        while (node && node !== document) {
            if (node.nodeType === 1 && node.nodeName.toLowerCase() === 'button' &&
                $(node).find('i.ureport-database').length > 0) {
                btn = node;
                break;
            }
            node = node.parentNode;
        }
        if (!btn) {
            return;
        }
        e.preventDefault();
        e.stopPropagation();
        $(btn).attr('title', '从数据管理选择数据源');
        openPicker($(btn));
    }, true);
})(window, document, jQuery);
