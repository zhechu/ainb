package cn.enlev.ainb.module.system.api.menu.dto;

import lombok.Data;

/**
 * 菜单精简信息 Response DTO
 *
 * 只带<b>识别一个节点</b>要用的字段，不是 {@code MenuDO} 的镜像 ——
 * 调用方要回答的是「这个节点在不在、它的 id 是多少、它属于哪个模块」，
 * 而不是「它的图标是什么」。多带一列就多一处将来会漂移的拷贝。
 *
 * <p>⚠️ {@code path} 与 {@code component} 是为「按模块认出整棵子树」加的：
 * {@code name} 管理员随时能改、{@code id} 每个环境都不一样，
 * 而组件路径（{@code qlzg/project/index}）是代码里的事实，改不动。
 * 菜单种子 Runner 判「这个模块装过没有」用的就是它，见
 * {@code QlzgMenuSeedRunner} 的幂等口径。
 *
 * @author 走进新时代
 */
@Data
public class MenuSimpleRespDTO {

    /**
     * 菜单编号
     */
    private Long id;
    /**
     * 菜单名称
     */
    private String name;
    /**
     * 父菜单编号
     */
    private Long parentId;
    /**
     * 类型：1 目录 / 2 菜单 / 3 按钮
     */
    private Integer type;
    /**
     * 路由地址。按钮是空串
     */
    private String path;
    /**
     * 组件路径，例如 {@code qlzg/project/index}。目录与按钮是空
     */
    private String component;

}
