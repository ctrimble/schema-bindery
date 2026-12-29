//// build
Order order = Order.builder()
    .id("ABC-1")
    .status(Order.Status.NEW)
    .lines(List.of(Order.LinesItem.builder().sku("mug").quantity(2).build()))
    .payment(Order.Payment.Card.builder().last4("4242").build())
    .build();

System.out.println(mapper.writeValueAsString(order));

//// read
String json = """
    {
      "id": "ABC-2",
      "status": "new",
      "lines": [{"sku": "teapot", "quantity": 1}, {"sku": "cup", "quantity": 6}],
      "payment": {"kind": "invoice", "dueDate": "2027-01-31"},
      "giftWrap": true
    }
    """;
Order received = mapper.readValue(json, Order.class);

System.out.println(received.id() + " is " + received.status());
for (Order.LinesItem item : received.lines()) {
  System.out.println(item.quantity() + " x " + item.sku());
}

//// payment
Order.Payment cash = Order.Payment.of("cash");

for (Order.Payment payment : List.of(order.payment(), received.payment(), cash)) {
  if (payment instanceof Order.Payment.Card byCard) {
    System.out.println("Card ending in " + byCard.last4());
  } else if (payment instanceof Order.Payment.Invoice invoice) {
    System.out.println("Invoice due on " + invoice.dueDate());
  } else if (payment instanceof Order.Payment.OfString text) {
    System.out.println("Paid in " + text.value());
  }
}

//// change
Order.LinesItem teapots = received.lines().get(0).toBuilder().quantity(0).build();
Order changed = received.toBuilder()
    .status(Order.Status.SHIPPED)
    .lines(List.of(teapots, received.lines().get(1)))
    .build();

System.out.println(changed.status() + ", " + changed.lines().get(0).quantity() + " teapots");

//// check
List<Violation> violations = Binder.create().validate(changed);

for (Violation violation : violations) {
  System.out.println(violation.at() + " " + violation.message());
}

//// write
Order fixed = changed.toBuilder()
    .lines(List.of(teapots.toBuilder().quantity(2).build(), changed.lines().get(1)))
    .build();

System.out.println(mapper.writeValueAsString(fixed));
