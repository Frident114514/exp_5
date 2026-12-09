package edu.szu.moments.media.search;

import java.util.List;

import edu.szu.moments.media.search.SearchModels.CampusEntityItem;

/**
 * 与 M02 约定的只读校园实体目录端口（菜品 DISH / 老师 TEACHER）。
 * M02 合入对应实体服务后实现此接口即可无缝接入；未实现前默认返回空目录。
 */
public interface CampusEntityCatalogPort {
    List<CampusEntityItem> listActiveEntities();
}
