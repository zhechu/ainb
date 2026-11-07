package cn.enlev.ainb.module.qlzg.dal.mysql.material;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialFieldDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 资料抽取字段 Mapper
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgMaterialFieldMapper extends BaseMapperX<QlzgMaterialFieldDO> {

    default List<QlzgMaterialFieldDO> selectListByMaterialId(Long materialId) {
        return selectList(new LambdaQueryWrapperX<QlzgMaterialFieldDO>()
                .eq(QlzgMaterialFieldDO::getMaterialId, materialId)
                .orderByAsc(QlzgMaterialFieldDO::getPageNo)
                .orderByAsc(QlzgMaterialFieldDO::getId));
    }

    /**
     * 一份资料被删除时，连带删掉它抽取出来的字段
     *
     * <p>🔴 必须删：留着就是<b>悬空行</b> —— {@code material_id} 指向一行已逻辑删除的资料，
     * 而「从资料抽取的结构化字段」列表页是按 material_id 查的，
     * 于是这些字段既不会显示（父行没了）、又永远占着 {@code confirmed = 0} 的统计口径。
     * 后者的表现是「闸 A 永远差几个字段没确认，但界面上找不到是哪几个」。
     */
    default int deleteByMaterialId(Long materialId) {
        return delete(QlzgMaterialFieldDO::getMaterialId, materialId);
    }

    /**
     * 🔴 未确认的抽取字段 —— 闸 A 的前置校验用
     *
     * <p>未确认的抽取值<b>不得</b>进 {@code qlzg_report_field}。
     * 这条不是「建议人工过一眼」：OCR 把「128.56 ㎡」读成「128.96 ㎡」时
     * 没有任何机制会发现 —— 数字合法、单位对得上、量级也正常。
     * 让它直接进报告字段，等于把一次识别错误变成一份盖章的评估报告。
     */
    default List<QlzgMaterialFieldDO> selectUnconfirmedListByMaterialIds(Collection<Long> materialIds) {
        return selectList(new LambdaQueryWrapperX<QlzgMaterialFieldDO>()
                .in(QlzgMaterialFieldDO::getMaterialId, materialIds)
                .eq(QlzgMaterialFieldDO::getConfirmed, false));
    }

}
