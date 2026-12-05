// ============================================================
// AI 辅助说明：本文件由 AI 辅助生成/修改
// 生成内容：OrderController 骨架（类声明、注解、字段）
// 人工修改：全部方法体由本人手写；[P2-9] 统一缩进、清理已完成步骤的待办注释
// 审查状态：待人工审查
// ============================================================
package com.shopsphere.controller;

import com.shopsphere.common.OrderStatus;
import com.shopsphere.entity.Order;
import com.shopsphere.entity.OrderItem;
import com.shopsphere.repository.MailLogRepository;
import com.shopsphere.service.CartService;
import com.shopsphere.service.OrderService;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

/**
 * 结算 + 我的订单。
 *
 * <p>路径规划：
 * <pre>
 * GET  /checkout          结算页（展示购物车 + 收货表单）
 * POST /order/create      提交订单（成功后重定向到订单详情）
 * GET  /orders            我的订单列表
 * GET  /orders/{id}       订单详情
 * POST /orders/{id}/pay   模拟付款
 * POST /orders/{id}/cancel   用户取消（仅待付款）
 * POST /orders/{id}/confirm  确认收货（仅已发货）
 * </pre>
 * 这些路径都已在 LoginInterceptor 的拦截范围内（/checkout 与 /order/** 与 /orders/**）。
 *
 * <p>[P2-9] 本文件历史版本缩进混乱（1 空格 / 2 空格 / 5 空格混用），已整体按 4 空格重排，
 * 逻辑一行未改。
 */
@Controller
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;
    private final CartService cartService;

    /**
     * [AI辅助 Day8] 邮件发送记录（订单详情页显示"通知邮件已发送至 xxx"）。
     * 纯查询，按项目惯例直接调 Repository，不隔一层 Service。
     */
    private final MailLogRepository mailLogRepository;

    /**
     * 结算页 GET /checkout。
     *
     * <p>model 需要三样：
     * items —— 购物车项（让用户确认买什么）；
     * totalAmount —— 合计（与购物车页同一口径）；
     * cartCount 由 CartCountAdvice 全局注入，这里不用管。
     */
    @GetMapping("/checkout")
    public String checkout(HttpSession session, Model model) {
        Long userId = (Long) session.getAttribute("userId");
        model.addAttribute("items", cartService.getItems(userId));
        model.addAttribute("totalAmount", cartService.getTotalAmount(userId));
        return "checkout";
    }

    /**
     * 提交订单 POST /order/create。
     *
     * <p>成功 → 重定向到 /orders/{新订单id}（PRG，避免刷新重复下单）；
     * 失败 → flash error + 重定向回 /checkout（让用户改了再提交）。
     */
    @PostMapping("/order/create")
    public String create(@RequestParam String receiverName,
                         @RequestParam String receiverPhone,
                         @RequestParam String receiverAddress,
                         @RequestParam(required = false) String remark,
                         HttpSession session,
                         RedirectAttributes redirectAttributes) {
        Long userId = (Long) session.getAttribute("userId");
        try {
            Order order = orderService.createOrder(
                    userId, receiverName, receiverPhone, receiverAddress, remark);
            return "redirect:/orders/" + order.getId();
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return "redirect:/checkout";
        }
    }

    /** 我的订单列表 GET /orders。 */
    @GetMapping("/orders")
    public String list(HttpSession session, Model model) {
        Long userId = (Long) session.getAttribute("userId");
        model.addAttribute("orders", orderService.listByUser(userId));
        return "orders";
    }

    /**
     * 订单详情 GET /orders/{id}。
     *
     * <p>⚠️ 必须走 orderService.getOwnedOrder(userId, id)（内部按 user_id 过滤），
     * 不能直接 findById——否则改个 id 就能看别人订单（越权）。
     */
    @GetMapping("/orders/{id}")
    public String detail(@PathVariable Long id, HttpSession session, Model model,
                         @RequestParam(required = false) String paid,
                         @RequestParam(required = false) String method) {
        Long userId = (Long) session.getAttribute("userId");
        try {
            Order order = orderService.getOwnedOrder(userId, id);
            List<OrderItem> items = orderService.getItems(id);
            model.addAttribute("order", order);
            model.addAttribute("items", items);
            // [改版] 收银台付款成功后回跳 ?paid=1&method=XXX，详情页顶部显示支付结果卡
            boolean isPaid = "1".equals(paid);
            model.addAttribute("paid", isPaid);
            if (isPaid) {
                model.addAttribute("payMethod", payMethodLabel(payMethodCode(method)));
            }
            // [AI辅助 Day8] 通知邮件记录：页面据此显示"已发送/未发送 + 邮箱 + 时间"
            model.addAttribute("mailLogs", mailLogRepository.findByOrderIdOrderByIdAsc(id));
            return "order-detail";
        } catch (IllegalArgumentException e) {
            return "redirect:/orders";     // 订单不存在/不是自己的 → 回列表
        }
    }

    /**
     * [美颜改版] 收银台页面 GET /orders/{id}/pay。
     *
     * <p>为什么把"付款"拆成 GET 页面 + POST 提交：
     * 原来订单详情上是一个"模拟付款"按钮，点一下直接改状态，没有任何支付过程的界面感。
     * 现在先进入收银台（显示应付金额、订单号、商品、三种支付方式），再点"确认支付"提交，
     * 更接近真实电商的付款动线；后端仍然复用 OrderService.pay() 这一套状态机与事务。
     *
     * <p>只允许"待付款"订单进收银台：已付款/已取消/已发货的订单直接退回详情页并提示，
     * 避免用户看到可支付界面却提交失败。
     */
    @GetMapping("/orders/{id}/pay")
    public String payPage(@PathVariable Long id, HttpSession session, Model model,
                          RedirectAttributes redirectAttributes) {
        Long userId = (Long) session.getAttribute("userId");
        try {
            Order order = orderService.getOwnedOrder(userId, id);
            if (order.getStatus() != OrderStatus.CREATED) {
                redirectAttributes.addFlashAttribute("error",
                        "该订单当前状态为「" + order.getStatus().getLabel() + "」，无需重复支付");
                return "redirect:/orders/" + id;
            }
            model.addAttribute("order", order);
            model.addAttribute("items", orderService.getItems(id));
            return "pay";
        } catch (IllegalArgumentException e) {
            return "redirect:/orders";
        }
    }

    /**
     * 模拟付款 POST /orders/{id}/pay。
     *
     * <p>method：收银台选中的支付方式（WECHAT / ALIPAY / CARD），只用于回显"通过什么方式支付"。
     * 白名单之外的值（包括不传）一律按微信支付处理——不落库、不参与任何业务判断，
     * 所以不存在"伪造支付方式绕过状态机"的风险。
     */
    @PostMapping("/orders/{id}/pay")
    public String pay(@PathVariable Long id,
                      @RequestParam(required = false) String method,
                      HttpSession session,
                      RedirectAttributes redirectAttributes) {
        Long userId = (Long) session.getAttribute("userId");
        String code = payMethodCode(method);
        try {
            orderService.pay(userId, id);
            // 支付方式跟着 URL 回传（而不是 flash）：刷新/收藏这个地址仍能看到"通过什么方式付的"
            return "redirect:/orders/" + id + "?paid=1&method=" + code;
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return "redirect:/orders/" + id;
        }
    }

    /** 支付方式白名单归一：未知值（含不传）按微信支付兜底，不报错、不落库。 */
    private String payMethodCode(String method) {
        if ("ALIPAY".equals(method) || "CARD".equals(method)) {
            return method;
        }
        return "WECHAT";
    }

    /** 支付方式代码 → 页面展示用的中文名。 */
    private String payMethodLabel(String code) {
        return switch (code) {
            case "ALIPAY" -> "支付宝";
            case "CARD" -> "银行卡";
            default -> "微信支付";
        };
    }

    /**
     * [AI辅助 P1-3] 用户取消自己的待付款订单 POST /orders/{id}/cancel。
     * Service 侧校验：订单归属 + 只有 CREATED 可自行取消（已付款走后台）。
     */
    @PostMapping("/orders/{id}/cancel")
    public String cancel(@PathVariable Long id,
                         HttpSession session,
                         RedirectAttributes redirectAttributes) {
        Long userId = (Long) session.getAttribute("userId");
        try {
            orderService.cancelByUser(userId, id);
            redirectAttributes.addFlashAttribute("msg", "订单已取消，库存已回补");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/orders/" + id;
    }

    /**
     * [AI辅助 P1-3] 用户确认收货 POST /orders/{id}/confirm（SHIPPED → COMPLETED）。
     * 这是状态机里 COMPLETED 的唯一入口（P1-3 修复前该状态无任何流转可达）。
     */
    @PostMapping("/orders/{id}/confirm")
    public String confirm(@PathVariable Long id,
                          HttpSession session,
                          RedirectAttributes redirectAttributes) {
        Long userId = (Long) session.getAttribute("userId");
        try {
            orderService.confirmByUser(userId, id);
            redirectAttributes.addFlashAttribute("msg", "已确认收货，感谢购买！");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/orders/" + id;
    }
}
