// ============================================================
// AI 辅助说明：本文件由 AI 辅助生成/修改
// 生成内容：PayFlowTest —— 模拟支付（收银台）闭环回归测试
// 人工修改：无
// 审查状态：待人工审查
// ============================================================
package com.shopsphere;

import com.shopsphere.common.OrderStatus;
import com.shopsphere.common.ProductStatus;
import com.shopsphere.entity.Category;
import com.shopsphere.entity.Order;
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

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 模拟支付（收银台）集成测试。
 *
 * <p>本次改版把"点一下按钮就付款"升级成了收银台动线：
 * <pre>
 * 订单详情「去支付」→ GET /orders/{id}/pay（选微信/支付宝/银行卡）
 *                  → POST /orders/{id}/pay（提交 method）→ 回详情页 ?paid=1
 * </pre>
 * 后端仍然复用 OrderService.pay()：状态守卫、销量累加、付款邮件都在那一个事务里。
 *
 * <p>本类验证四件事：
 * <ol>
 *   <li>待付款订单能打开收银台，三种支付方式与应付金额都渲染出来；</li>
 *   <li>已付款订单不能再进收银台（退回详情并提示），避免"能进界面但提交失败"；</li>
 *   <li>选支付宝支付：状态变 PAID，详情页出现「支付成功 + 支付宝」；</li>
 *   <li>不传 method 时按微信支付兜底（老调用方式不破坏）。</li>
 * </ol>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PayFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private CartItemRepository cartItemRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @BeforeEach
    void setUp() {
        // 外键顺序：明细 → 订单 → 购物车 → 商品 → 分类
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        cartItemRepository.deleteAll();
        productRepository.deleteAll();
        categoryRepository.deleteAll();

        Category category = new Category();
        category.setName("支付测试分类");
        category.setSortOrder(1);
        categoryRepository.save(category);

        Product p = new Product();
        p.setName("支付测试商品");
        p.setDescription("收银台测试商品");
        p.setPrice(new BigDecimal("88.00"));
        p.setStock(20);
        p.setCategoryId(category.getId());
        p.setImageUrl("/images/p01.jpg");
        p.setStatus(ProductStatus.ON_SALE);
        p.setSales(0);
        productRepository.save(p);
    }

    private MockHttpSession loginAsUser(String name) throws Exception {
        mockMvc.perform(post("/register")
                        .param("username", name)
                        .param("password", "123456")
                        .param("email", name + "@example.com"))
                .andExpect(status().is3xxRedirection());
        MvcResult login = mockMvc.perform(post("/login")
                        .param("username", name)
                        .param("password", "123456"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private Long createOrder(MockHttpSession session) throws Exception {
        mockMvc.perform(post("/cart/add")
                        .param("productId", productRepository.findAll().get(0).getId().toString())
                        .param("quantity", "2")
                        .session(session))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(post("/order/create")
                        .param("receiverName", "支付测试收货人")
                        .param("receiverPhone", "13500135000")
                        .param("receiverAddress", "南京市鼓楼区测试路 9 号")
                        .session(session))
                .andExpect(status().is3xxRedirection());
        return orderRepository.findAll().get(0).getId();
    }

    @Test
    @DisplayName("待付款订单能打开收银台：三种支付方式、应付金额、订单号都在页面上")
    void payPageShowsMethodsAndAmount() throws Exception {
        MockHttpSession session = loginAsUser("pay_user1");
        Long orderId = createOrder(session);

        mockMvc.perform(get("/orders/" + orderId + "/pay").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("微信支付")))
                .andExpect(content().string(containsString("支付宝")))
                .andExpect(content().string(containsString("银行卡")))
                .andExpect(content().string(containsString("确认支付")))
                .andExpect(content().string(containsString("88.00")))
                .andExpect(content().string(containsString("支付测试商品")))
                .andExpect(content().string(containsString("name=\"method\"")));
    }

    @Test
    @DisplayName("已付款订单不能再进收银台：退详情页并提示「无需重复支付」")
    void paidOrderCannotOpenPayPage() throws Exception {
        MockHttpSession session = loginAsUser("pay_user2");
        Long orderId = createOrder(session);

        mockMvc.perform(post("/orders/" + orderId + "/pay").session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/orders/" + orderId + "?paid=1&method=WECHAT"));

        // 第二次进收银台：应被挡回详情页（不是 200 页面）
        mockMvc.perform(get("/orders/" + orderId + "/pay").session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/orders/" + orderId));
    }

    @Test
    @DisplayName("选支付宝支付：状态变 PAID，详情页显示「支付成功 · 支付宝」")
    void payWithAlipayMarksPaidAndShowsResult() throws Exception {
        MockHttpSession session = loginAsUser("pay_user3");
        Long orderId = createOrder(session);

        mockMvc.perform(post("/orders/" + orderId + "/pay")
                        .param("method", "ALIPAY")
                        .session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/orders/" + orderId + "?paid=1&method=ALIPAY"));

        Order paid = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.PAID, paid.getStatus(), "支付后状态应为 PAID");
        assertTrue(paid.getPaidAt() != null, "付款时间应落值");

        // 支付成功页（详情 + ?paid=1）：横幅 + 支付方式
        mockMvc.perform(get("/orders/" + orderId).param("paid", "1").param("method", "ALIPAY").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("支付成功")))
                .andExpect(content().string(containsString("支付宝")));
    }

    @Test
    @DisplayName("不传 method（老调用方式）也能付款：按微信支付兜底")
    void payWithoutMethodDefaultsToWechat() throws Exception {
        MockHttpSession session = loginAsUser("pay_user4");
        Long orderId = createOrder(session);

        mockMvc.perform(post("/orders/" + orderId + "/pay").session(session))
                .andExpect(status().is3xxRedirection());

        assertEquals(OrderStatus.PAID, orderRepository.findById(orderId).orElseThrow().getStatus());
        mockMvc.perform(get("/orders/" + orderId).param("paid", "1").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("微信支付")));
    }

    @Test
    @DisplayName("未登录访问收银台：跳登录页，不泄露订单信息")
    void guestCannotOpenPayPage() throws Exception {
        MockHttpSession session = loginAsUser("pay_user5");
        Long orderId = createOrder(session);

        mockMvc.perform(get("/orders/" + orderId + "/pay"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }
}
