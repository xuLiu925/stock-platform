package com.example.stock.backtest.engine;

import java.util.Map;

/**
 * 策略模式：每种策略一个实现，注册为 Spring Bean，按 name() 查找。新增策略只需新增一个类。
 * <p>
 * Strategy 本身无状态（单例），create() 为每次回测生成一个有状态的 {@link SignalGenerator}。
 */
public interface Strategy {

    /** 唯一名称，接口参数里用这个名字 */
    String name();

    String description();

    /** 参数默认值；用户传入的参数会覆盖同名默认值 */
    Map<String, Double> defaultParams();

    /**
     * @param params 已经合并了默认值的参数
     * @throws IllegalArgumentException 参数不合法
     */
    SignalGenerator create(Map<String, Double> params);
}
