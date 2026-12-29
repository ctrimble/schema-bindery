Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
Cart cart = mapper.readValue(
    "{\"customer\": {}, \"lines\": [{\"sku\": \"A-1\", \"quantity\": 2}, {\"sku\": \"B-7\", \"quantity\": 0}]}", Cart.class);

validator.validate(cart).stream()
    .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
    .sorted()
    .forEach(System.out::println);
