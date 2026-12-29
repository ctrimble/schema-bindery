Signup signup = mapper.readValue("{\"name\": \"\", \"age\": \"seven\"}", Signup.class);

for (Violation violation : Binder.create().validate(signup)) {
  System.out.println(violation);
}
System.out.println(signup.getAge() + " " + signup.getUnfitValues());
