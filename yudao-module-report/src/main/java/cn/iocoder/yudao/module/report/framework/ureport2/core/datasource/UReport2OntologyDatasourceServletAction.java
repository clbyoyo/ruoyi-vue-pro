package cn.iocoder.yudao.module.report.framework.ureport2.core.datasource;

import com.bstek.ureport.console.WriteJsonServletAction;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

import java.io.IOException;

/**
 * UReport2 设计器：列出「数据管理」中可选的 JDBC 数据源
 *
 * <p>URL 为 {@code /ureport/ontologyDatasource}，位于 {@code UReport2SecurityFilter} 之后，
 * 需要 UReport2 设计权限；仅返回名称、编码、类型与 JDBC 地址，不返回账号密码。
 * 每次请求都会刷新一次内置数据源注册，因此数据管理侧新增/修改/删除配置无需重启服务。</p>
 *
 * @author yudao
 */
@RequiredArgsConstructor
public class UReport2OntologyDatasourceServletAction extends WriteJsonServletAction {

    private final UReport2OntologyDatasourceRegistry registry;

    @Override
    public void execute(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        writeObjectToJson(resp, registry.refresh());
    }

    @Override
    public String url() {
        return "/ontologyDatasource";
    }
}
