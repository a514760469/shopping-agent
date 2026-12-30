package ai.lifo.spai.shopping.config;

/**
 * @author zhanglifeng
 * @since 2026-12-29
 */
public interface ToolNames {
    // 导购
    String SEARCH_PRODUCTS = "searchProducts";
    String FILTER_PRODUCTS = "filterProducts";
    String GET_FILTERS = "getFilters";
    String GET_SORT_OPTIONS = "getSortOptions";
    String GET_PRODUCT_DETAILS = "getProductDetails";
    String GET_PRODUCT_REVIEWS = "getProductReviews";
    String GET_DELIVERY_TIME = "getDeliveryTime";
    String GET_WISHLIST = "getWishlist";
    String ADD_TO_WISHLIST = "addToWishlist";
    String PRODUCT_RAG_SEARCH = "productRagSearch";
    // 交易
    String ADD_TO_CART = "addToCart";
    String GET_CART = "getCart";
    String CHECKOUT = "checkout";
    String GET_ADDRESSES = "getAddresses";
    String SELECT_ADDRESS = "selectAddress";
    String INITIATE_PAYMENT = "initiatePayment";
    String GET_PAYMENT_STATUS = "getPaymentStatus";

    // 售后
    String GET_ORDERS = "getOrders";
    String GET_ORDER_DETAILS = "getOrderDetails";
    String CANCEL_ORDER = "cancelOrder";
    String RETURN_ORDER_ITEM = "returnOrderItem";
    String GET_SHIPMENTS = "getShipments";
//    String SEND_DELIVERY_OTP = "sendDeliveryOtp";
    String SUBMIT_PRODUCT_REVIEW = "submitProductReview";
    String SUBMIT_SHIPMENT_REVIEW = "submitShipmentReview";
    String GET_TICKETS = "getTickets";
    String GET_TICKET_DETAILS = "getTicketDetails";

    // 创建客服工单
    String CREATE_TICKET = "createTicket";
    String ADD_TICKET_COMMENT = "addTicketComment";

    String GET_SHIPMENT_STATUS = "getShipmentStatus";
    String CONFIRM_DELIVERY = "confirmDelivery";
}
