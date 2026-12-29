Release mit = mapper.readValue("{\"license\": \"MIT\"}", Release.class);
Release own = mapper.readValue("{\"license\": \"Our own\"}", Release.class);

System.out.println(mit.license().equals(Release.License.MIT));
System.out.println(own.license().equals(Release.License.of("Our own")));
