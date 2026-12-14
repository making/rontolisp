package com.example.greeters;

import com.example.Greeter;

public class Japanese implements Greeter {

    @Override
    public String greet(String name) {
        return "こんにちは、" + name + "さん";
    }

}
