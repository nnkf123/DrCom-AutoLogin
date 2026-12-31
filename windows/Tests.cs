using System;
using System.Text;

namespace LightLink {
    static class Tests {
        static void Check(bool ok) { if(!ok) throw new Exception("Policy assertion failed"); }
        static void Main() {
            var ranges=new[]{"10.41","10.42"};
            Check(Policy.Match("10.41.1.1",ranges,false,false,"Demo","Demo"));
            Check(!Policy.Match("10.41.1.1",ranges,false,true,null,"Demo"));
            Check(!Policy.Match("10.41.1.1",ranges,false,true,"demo","Demo"));
            Check(!Policy.Match("192.168.1.1",ranges,false,true,"Demo","Demo"));
            Check(!Policy.Match("10.42.1.1",ranges,true,false,null,""));
            Check(Policy.Match("10.42.1.1",ranges,true,true,null,""));
            foreach(var host in new[]{"1.1.1.1","127.0.0.1","10.0.0.1@other","10.0.0.1:80","10.0.0.01","172.32.1.1"}) Check(!Policy.Private(host));
            Check(!Policy.Prefix("10.256") && !Policy.Prefix("10.00"));
            Check(Policy.Classify("DDDDD upass")==Page.Login);
            Check(Policy.Classify("注销")==Page.Online);
            Check(Policy.Classify("密码错误 DDDDD upass")==Page.Bad);
            Check(Policy.Classify("DDDDD upass 此时间段禁止使用")==Page.Denied);
            Check(Policy.Classify("unknown")==Page.Unknown);
            Check(Encoding.ASCII.GetString(Policy.Form("test+1","demo")).ToUpperInvariant().Contains("TEST%2B1&UPASS=64B8D64C0D95F9210BDB90C8960313E4123456782&"));
            Check(!Policy.Eligible(new long[]{0,30,60},90) && Policy.Eligible(new long[]{0,30,60},300));
            Check(!Policy.Eligible(new long[]{0},29) && Policy.Eligible(new long[]{0},30));
            for(int flags=0;flags<32;flags++) {
                var attempts=(flags&16)>0 ? new long[]{75} : new long[0];
                Check(Policy.MaySend((flags&1)!=0,(flags&2)!=0,(flags&4)!=0,(flags&8)!=0?3:0,attempts,90)==(flags==3));
            }
            var sample=new Profile { Host="172.19.0.1",Ssid="Sample",Prefixes=ranges };
            Check(sample.Valid());
            sample.Auto=true;
            Check(!sample.Valid());
            sample.SetSecret(new byte[]{1,2});
            Check(sample.Valid());
            Check(!sample.SameTarget(new Profile { Host="172.19.0.2",Ssid="Sample",Prefixes=ranges }));
            var date=new DateTime(2030,1,1,23,40,0);
            for(int i=0;i<=35;i++) Check(Policy.Fast(date.AddMinutes(i))==(i<=10 || i>=17&&i<=25 || i>=27&&i<=33));
            var p=new Profile();
            p.SetSecret(new byte[]{11,22,33});
            Check(p.Body()[1]==22);
            Console.WriteLine("Windows network policy, form, DPAPI and schedule checks passed.");
        }
    }
}
