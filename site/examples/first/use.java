SchemaCatalog schemas = SchemaCatalog.of(Schemas.class);

System.out.println(Json.writePretty(schemas.schema(Book.class)));
