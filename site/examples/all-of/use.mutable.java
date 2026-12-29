List<PricedLike> priced = List.of(
    mapper.readValue("{\"number\": \"R-7\", \"date\": \"2026-12-29\", \"total\": 40}", Invoice.class),
    mapper.readValue("{\"total\": 2.5}", Priced.class));

BigDecimal sum = priced.stream().map(PricedLike::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
System.out.println(sum);
