package com.example.greeters;

import com.example.Greeter;

public class English implements Greeter {

    @Override
    public String greet(String name) {
        return "Hello, " + name + "!";
    }

}
