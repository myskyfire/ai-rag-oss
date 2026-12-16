package com.airag.common.response;

import java.util.List;

/**
 * 分页响应包装类。
 * <p>
 * 所有列表接口应通过此类返回，与接口设计文档（HTTP-MCP）第 6.4 节保持一致：
 * {@code {pageNo, pageSize, total, list}}。
 * </p>
 *
 * @param <T> 列表元素类型
 * @author Copilot
 * @since 2026-06-24
 */
public class PageVO<T> {

    private Integer pageNo;
    private Integer pageSize;
    private Long total;
    private List<T> list;

    public PageVO() {
    }

    /**
     * 构建分页响应。
     *
     * @param pageNo   当前页码（从 1 开始）
     * @param pageSize 每页条数
     * @param total    总记录数
     * @param list     当前页数据
     */
    public PageVO(Integer pageNo, Integer pageSize, Long total, List<T> list) {
        this.pageNo = pageNo;
        this.pageSize = pageSize;
        this.total = total;
        this.list = list;
    }

    /**
     * 构建分页响应的静态工厂方法。
     *
     * @param pageNo   当前页码（从 1 开始）
     * @param pageSize 每页条数
     * @param total    总记录数
     * @param list     当前页数据
     * @param <T>      列表元素类型
     * @return 分页响应对象
     */
    public static <T> PageVO<T> of(Integer pageNo, Integer pageSize, Long total, List<T> list) {
        return new PageVO<T>(pageNo, pageSize, total, list);
    }

    public Integer getPageNo() {
        return pageNo;
    }

    public void setPageNo(Integer pageNo) {
        this.pageNo = pageNo;
    }

    public Integer getPageSize() {
        return pageSize;
    }

    public void setPageSize(Integer pageSize) {
        this.pageSize = pageSize;
    }

    public Long getTotal() {
        return total;
    }

    public void setTotal(Long total) {
        this.total = total;
    }

    public List<T> getList() {
        return list;
    }

    public void setList(List<T> list) {
        this.list = list;
    }
}
