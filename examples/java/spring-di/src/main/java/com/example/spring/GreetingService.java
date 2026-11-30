package com.example.spring;

public class GreetingService {

	private final Greeter greeter;

	public GreetingService(Greeter greeter) {
		this.greeter = greeter;
	}

	public String welcome(String name) {
		return this.greeter.greet(name);
	}

}
