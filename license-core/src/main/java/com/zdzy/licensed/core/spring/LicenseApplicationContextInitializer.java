package com.zdzy.licensed.core.spring;

import com.zdzy.licensed.core.LicenseException;
import com.zdzy.licensed.core.LicenseGuard;
import com.zdzy.licensed.core.LicenseManager;
import com.zdzy.licensed.core.LicenseProductRegistry;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Spring Boot 启动时校验全部已加载受保护产品的授权，任一无效则启动失败
 *
 * @author 陶添浩
 * @since 2026/12/28 17:32:31
 */
public class LicenseApplicationContextInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final Logger LOG = Logger.getLogger(LicenseApplicationContextInitializer.class.getName());

    /**
     * 发现全部受保护产品并逐一执行授权校验，全部通过后提示即将到期
     */
    @Override
    public void initialize(ConfigurableApplicationContext applicationContext) {
        ClassLoader classLoader = LicenseApplicationContextInitializer.class.getClassLoader();
        Set<Map.Entry<String, String>> discovered = LicenseProductRegistry.discover(classLoader);
        Set<String> products = new LinkedHashSet<String>();
        for (Map.Entry<String, String> product : discovered) {
            products.add(product.getKey());
        }
        LOG.warning("【启动授权校验流程】开始校验受保护产品, products=" + products);
        for (Map.Entry<String, String> product : discovered) {
            String productId = product.getKey();
            try {
                LicenseGuard.check(productId, product.getValue());
            } catch (LicenseException e) {
                LOG.warning("【启动授权校验流程】启动授权校验失败, product=" + e.getProductId()
                        + ", code=" + e.getErrorCode());
                throw e;
            } catch (RuntimeException e) {
                LOG.warning("【启动授权校验流程】启动授权校验异常, product=" + productId
                        + ", error=" + e.getClass().getSimpleName());
                throw e;
            }
        }
        LOG.warning("【启动授权校验流程】全部产品授权校验通过, products=" + products);
        // 首次校验可能发生在日志系统就绪之前，这里再提示一次
        LicenseManager.getInstance().remindExpiry();
    }
}
