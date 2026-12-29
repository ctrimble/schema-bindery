Class<?> type = Shipment.ParcelsItem.class;

String document = ShipmentSchema.class.getAnnotation(SchemaDocument.class).uri();
String at = type.getAnnotation(JsonSchema.class).at();
System.out.println(document + "#" + at);
