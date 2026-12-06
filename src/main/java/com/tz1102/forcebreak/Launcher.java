package com.tz1102.forcebreak;

public class Launcher {
    public static void main(String[] args) {
        if (System.getProperty("prism.order") == null) {
            System.setProperty("prism.order", "sw");
        }
        // 直接调用 App 的 main 方法
        App.main(args);
    }
}