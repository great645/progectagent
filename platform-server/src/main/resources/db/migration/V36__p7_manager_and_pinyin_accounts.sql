-- V36 P7 直属 CEO；演示账号改为姓名拼音，密码为拼音+demo123
UPDATE org.employee
SET job_level = 'P7'
WHERE employee_no IN ('E-FIN-01', 'E-SCM-01', 'E-SALES-01')
  AND (job_level IS NULL OR job_level = '');

UPDATE org.employee
SET manager_id = (SELECT id FROM org.employee WHERE employee_no = 'E-EXEC-01')
WHERE job_level = 'P7'
  AND employee_no <> 'E-EXEC-01';

-- 销售团队
UPDATE public.sys_user SET username = 'liming', password_hash = '$2a$10$GrM7dI7Ljviu.mNDj9q9L.Sou3ej8xHGJgcl4hRKR0zjfnFT.4NlS' WHERE id = 1;
UPDATE public.sys_user SET username = 'zhangwei', password_hash = '$2a$10$/9.A3Kofix4OiZATCW45KOn3hgZEiGBeKaqxKhsoMpMX9DwY0CAZ6' WHERE id = 2;
UPDATE public.sys_user SET username = 'wangfang', password_hash = '$2a$10$yzR0GmimQyA37W59iSONEujSlFGgYgItNi7Y/rw5FSlhlVapFyTO6' WHERE id = 3;
UPDATE public.sys_user SET username = 'chenqiang', password_hash = '$2a$10$zyCcJ3ZWCb3GiVshWaMcwOSGJgtEiSYKeUdZWrY/JPZao0tDezN0q' WHERE id = 4;
UPDATE public.sys_user SET username = 'liuyang', password_hash = '$2a$10$grtWCWMeEtv4wP1pQHqSYemK3RHyvoBPJPxFlkoFWxd1qhc0nF2De' WHERE id = 5;
UPDATE public.sys_user SET username = 'zhaoxue', password_hash = '$2a$10$OUeF0WnLh5Cyt4JbD9vjx.hd.zqMVDcyAK8tA2mhCEAvB4RmtngZq' WHERE id = 6;
UPDATE public.sys_user SET username = 'sunlei', password_hash = '$2a$10$pKBBu7FMLPZodHSdI3lboOBLvFW6xTz3qkld1O8.kXFLB8J6uMrNq' WHERE id = 7;
UPDATE public.sys_user SET username = 'zhanglei', password_hash = '$2a$10$vvv.lzodu3lDCfoTtHJm2ONLk970HLH6C9HAkKWynW/NsKqGqjxHq' WHERE id = 8;
UPDATE public.sys_user SET username = 'zhouli', password_hash = '$2a$10$ZT6KVGD/DLNlnhRomuDxwur8XcEQRMWDKBa5qOUYDNS2zMrDPLhVa' WHERE id = 9;
UPDATE public.sys_user SET username = 'wugang', password_hash = '$2a$10$SHuE/TZidzRoNdlIRQ2dRedQzR4DN7AwDKMaQblSpVVKziF.gDFwq' WHERE id = 10;
UPDATE public.sys_user SET username = 'zhenghua', password_hash = '$2a$10$.2pEjdq7Ub55mMfL27yIo.W6zg/au9TXOlnglW3uOXBp3fhsFPWUe' WHERE id = 11;
UPDATE public.sys_user SET username = 'linmin', password_hash = '$2a$10$yidshUcf43TG3wGgSniTsuVl5nvA196N/cr8C.7jzZ.J6vaZ0oX7a' WHERE id = 12;
UPDATE public.sys_user SET username = 'huangzong', password_hash = '$2a$10$.nqNbmiGfcPYl/OS6JT.neNIRWcY.reO1R6XPfnIYJg5avYHYPllK' WHERE id = 13;
UPDATE public.sys_user SET username = 'majie', password_hash = '$2a$10$ZSkyLU1ENvSLi2nPi3vpP.1sjsv4gz5f5mHmoKMnSBqSc6Gsonfli' WHERE id = 14;
UPDATE public.sys_user SET username = 'jiangwei', password_hash = '$2a$10$IaLTt/u8IkYItVLtjCUZi.Ymvl/G5Oy4gYrwqIqWEgQHEMQgZqLtW' WHERE id = 15;
UPDATE public.sys_user SET username = 'majie2', password_hash = '$2a$10$KQVaZnwXxlrikW4V93Z/puMF9J/md1.mps./CuVMoDlZIHBkZbDmG' WHERE id = 16;

-- 财务/供应链/管理层/HR/IT
UPDATE public.sys_user SET username = 'chenjing', password_hash = '$2a$10$TbsfMZjccmxM4T6sdAb16OHdfw.dBgHFv50BaCNYgq./AqEv9V4x2',
    display_name = '陈静（财务经理）' WHERE id = 20;
UPDATE public.sys_user SET username = 'wangqiang', password_hash = '$2a$10$PBAMyIintSWR1XG1fka.7OR4cROQwSg82stxrNzV45jG.pmiCIwYe',
    display_name = '王强（供应链经理）' WHERE id = 21;
UPDATE public.sys_user SET username = 'liujianguo', password_hash = '$2a$10$EWghrHd8hFzMNA4J5AVpIekj7zGDIjSrckSUyCVLBqyoymQXpEgOi',
    display_name = '刘建国（总经理）' WHERE id = 22;
UPDATE public.sys_user SET username = 'wangmin', password_hash = '$2a$10$8667J2c3h2skSmV6p6lQw.g3DQudsCUu2bZrcMvkwqm7EGepl3NZa',
    display_name = '王敏（HR）' WHERE id = 30;
UPDATE public.sys_user SET username = 'zhangming', password_hash = '$2a$10$jJ/Jm5OAZPm8bfjNsEXUN.0ppV4mWefpv6tOLddY41kpbLK.hTJF.',
    display_name = '张明（IT经理）' WHERE id = 31;
UPDATE public.sys_user SET username = 'xiaoa', password_hash = '$2a$10$hj2rdQ7jpTraSu4sRHBuhuh25wUC5z6NMN/2qaVhkgVA2ZvTidW7S',
    display_name = '小A（IT）' WHERE id = 32;
