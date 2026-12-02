package jebris.controller;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import jebris.extension.opportunity.InboxRuntime;

/** 웹 앱이 멈출 때 알림함 동기화 스레드를 정리한다 (P2-C2). 재배포 때 스레드가 남지 않게 하기 위해서다. */
@WebListener
public class InboxShutdownListener implements ServletContextListener {

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        InboxRuntime.shutdown();
    }
}
