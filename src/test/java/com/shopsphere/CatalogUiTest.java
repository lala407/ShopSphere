// ============================================================
// AI 辅助说明：本文件由 AI 辅助生成/修改
// 生成内容：CatalogUiTest —— 前台改版回归（排序 + 实拍图 + 商品卡结构）
// 人工修改：无
// 审查状态：待人工审查
// ============================================================
package com.shopsphere;

import com.shopsphere.common.ProductStatus;
import com.shopsphere.entity.Category;
import com.shopsphere.entity.Product;
import com.shopsphere.repository.CartItemRepository;
import com.shopsphere.repository.CategoryRepository;
import com.shopsphere.repository.OrderItemRepository;
import com.shopsphere.repository.OrderRepository;
import com.shopsphere.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 前台改版回归测试。
 *
 * <p>改版的三个承诺，各用一条可执行断言兜住：
 * <ol>
 *   <li>商品列表能按价格/销量排序（sort 参数只走白名单，非法值回落综合）；</li>
 *   <li>商品图是<b>本地实拍图 pNN.jpg</b>，不再是带文字的占位 SVG
 *       —— 直接把 20 个 classpath 资源挨个打开，缺一张就红；</li>
 *   <li>商品卡与详情页的核心钩子（p-card / 立即购买 / 数量步进器）存在，
 *       防止以后改样式把购买入口弄丢。</li>
 * </ol>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CatalogUiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private CartItemRepository cartItemRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @BeforeEach
    void setUp() {
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        cartItemRepository.deleteAll();
        productRepository.deleteAll();
        categoryRepository.deleteAll();

        Category category = new Category();
        category.setName("排序测试分类");
        category.setSortOrder(1);
        categoryRepository.save(category);

        // 故意按"中、高、低"顺序插入，确保排序不是碰巧命中插入顺序
        saveProduct("中价商品", "300.00", 30, category.getId());
        saveProduct("高价商品", "900.00", 10, category.getId());
        saveProduct("低价商品", "90.00", 99, category.getId());
    }

    private void saveProduct(String name, String price, int sales, Long categoryId) {
        Product p = new Product();
        p.setName(name);
        p.setDescription(name + " 描述");
        p.setPrice(new BigDecimal(price));
        p.setStock(100);
        p.setCategoryId(categoryId);
        p.setImageUrl("/images/p01.jpg");
        p.setStatus(ProductStatus.ON_SALE);
        p.setSales(sales);
        productRepository.save(p);
    }

    private String homeHtml(String query) throws Exception {
        MvcResult r = mockMvc.perform(get("/" + (query == null ? "" : query)))
                .andExpect(status().isOk())
                .andReturn();
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("价格升序：区间顺序为 低价 → 中价 → 高价")
    void sortByPriceAsc() throws Exception {
        String html = homeHtml("?sort=price_asc");
        int low = html.indexOf("低价商品");
        int mid = html.indexOf("中价商品");
        int high = html.indexOf("高价商品");
        assertTrue(low > 0 && mid > 0 && high > 0, "三种商品都应出现在首页");
        assertTrue(low < mid && mid < high, "价格升序时低价在前，实际位置：" + low + "/" + mid + "/" + high);
    }

    @Test
    @DisplayName("销量降序：卖得最多的排在前面")
    void sortBySales() throws Exception {
        String html = homeHtml("?sort=sales");
        int low = html.indexOf("低价商品");   // sales 99
        int mid = html.indexOf("中价商品");   // sales 30
        int high = html.indexOf("高价商品");  // sales 10
        assertTrue(low < mid && mid < high, "销量降序时 99 → 30 → 10");
    }

    @Test
    @DisplayName("非法 sort 值回落综合排序，不报错也不拼进 SQL")
    void illegalSortFallsBack() throws Exception {
        String html = homeHtml("?sort=price%3Bdrop%20table%20product");
        assertTrue(html.contains("p-card"), "页面应正常渲染商品卡");
        // 综合排序 = id 倒序：最后插入的「低价商品」在最前
        assertTrue(html.indexOf("低价商品") < html.indexOf("高价商品"), "应回落到 id 倒序");
    }

    @Test
    @DisplayName("20 张商品实拍图都在 classpath，且旧占位 SVG 已下线")
    void realProductImagesAreLocal() {
        for (int i = 1; i <= 20; i++) {
            String jpg = String.format("/static/images/p%02d.jpg", i);
            String svg = String.format("/static/images/p%02d.svg", i);
            assertNotNull(getClass().getResourceAsStream(jpg), "缺少实拍图 " + jpg);
            assertNull(getClass().getResourceAsStream(svg), "旧的文字占位图仍存在：" + svg);
        }
        assertNotNull(getClass().getResourceAsStream("/static/images/CREDITS.md"),
                "图片版权说明缺失（CC BY / CC BY-SA 要求署名）");
    }

    @Test
    @DisplayName("首页商品卡与详情页购买入口都在")
    void homeAndDetailKeepBuyEntry() throws Exception {
        Long id = productRepository.findAll().get(0).getId();
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("p-card")))
                .andExpect(content().string(containsString("/images/p01.jpg")))
                .andExpect(content().string(containsString("为你推荐")));

        mockMvc.perform(get("/product/" + id))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("立即购买")))
                .andExpect(content().string(containsString("加入购物车")))
                .andExpect(content().string(containsString("name=\"quantity\"")))
                .andExpect(content().string(containsString("7 天无理由")));
    }

    @Test
    @DisplayName("「立即购买」加购后直接进结算页（next=checkout）")
    void buyNowGoesStraightToCheckout() throws Exception {
        mockMvc.perform(post("/register")
                        .param("username", "ui_buyer")
                        .param("password", "123456")
                        .param("email", "ui_buyer@example.com"))
                .andExpect(status().is3xxRedirection());
        MvcResult login = mockMvc.perform(post("/login")
                        .param("username", "ui_buyer")
                        .param("password", "123456"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);

        Long id = productRepository.findAll().get(0).getId();
        mockMvc.perform(post("/cart/add")
                        .param("productId", id.toString())
                        .param("quantity", "1")
                        .param("next", "checkout")
                        .session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/checkout"));
    }
}
