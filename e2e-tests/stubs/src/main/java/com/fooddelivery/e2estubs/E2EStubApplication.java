package com.fooddelivery.e2estubs;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;

@SpringBootApplication
@EnableDiscoveryClient
public class E2EStubApplication {
	public static void main(String[] args) {
		SpringApplication.run(E2EStubApplication.class, args);
	}
}
