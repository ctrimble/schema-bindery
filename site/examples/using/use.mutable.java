//// build
Order.LinesItem line = new Order.LinesItem();
line.setSku("mug");
line.setQuantity(2);

Order.Payment.Card card = new Order.Payment.Card();
card.setLast4("4242");

Order order = new Order();
order.setId("ABC-1");
order.setStatus(Order.Status.NEW);
order.setLines(List.of(line));
order.setPayment(card);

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

System.out.println(received.getId() + " is " + received.getStatus());
for (Order.LinesItem item : received.getLines()) {
  System.out.println(item.getQuantity() + " x " + item.getSku());
}

//// payment
Order.Payment cash = Order.Payment.of("cash");

for (Order.Payment payment : List.of(order.getPayment(), received.getPayment(), cash)) {
  if (payment instanceof Order.Payment.Card byCard) {
    System.out.println("Card ending in " + byCard.getLast4());
  } else if (payment instanceof Order.Payment.Invoice invoice) {
    System.out.println("Invoice due on " + invoice.getDueDate());
  } else if (payment instanceof Order.Payment.OfString text) {
    System.out.println("Paid in " + text.value());
  }
}

//// change
received.setStatus(Order.Status.SHIPPED);
received.getLines().get(0).setQuantity(0);

System.out.println(received.getStatus() + ", " + received.getLines().get(0).getQuantity() + " teapots");

//// check
List<Violation> violations = Binder.create().validate(received);

for (Violation violation : violations) {
  System.out.println(violation.at() + " " + violation.message());
}

//// write
received.getLines().get(0).setQuantity(2);

System.out.println(mapper.writeValueAsString(received));
