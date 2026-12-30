package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyColumnRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftApplyReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyReverseReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyTableRespVO;

import java.util.List;

/**
 * AI 辅助建模（由数据库表反向生成本体）Service 接口
 *
 * @author yudao
 */
public interface AiOntologyReverseService {

    /**
     * 获得可选的数据库表列表
     *
     * @param datasourceId  数据管理中的数据源配置编号；为空时读系统主库
     * @param keyword       表名 / 表注释关键字，允许空
     * @param includeSystem 是否包含系统、框架、中间件表，默认 false
     * @return 表列表
     */
    List<AiOntologyTableRespVO> getTableList(Long datasourceId, String keyword, Boolean includeSystem);

    /**
     * 获得指定表的字段列表
     *
     * @param datasourceId 数据管理中的数据源配置编号；为空时读系统主库
     * @param tableName    表名
     * @return 字段列表
     */
    List<AiOntologyColumnRespVO> getColumnList(Long datasourceId, String tableName);

    /**
     * 生成草案：规则推断 + AI 语义增强，不落库
     *
     * @param reqVO 请求
     * @return 草案
     */
    AiOntologyDraftRespVO preview(AiOntologyReverseReqVO reqVO);

    /**
     * 应用草案：创建（或追加到已有）本体、对象类型、属性、关系类型
     *
     * @param reqVO 草案
     * @return 本体编号
     */
    Long applyDraft(AiOntologyDraftApplyReqVO reqVO);

}
