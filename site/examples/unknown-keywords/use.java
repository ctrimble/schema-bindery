Keyword column = Customer.class.getDeclaredField("id").getAnnotation(Keyword.class);

System.out.println(column.name());
System.out.println(Json.parse(String.join("", column.json())));
