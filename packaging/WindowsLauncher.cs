using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Windows.Forms;

[assembly: AssemblyTitle("JavaFX Terminal")]
[assembly: AssemblyDescription("SSH and Telnet terminal launcher")]
[assembly: AssemblyVersion("1.0.0.0")]
internal static class WindowsLauncher
{
    [STAThread]
    private static int Main(string[] args)
    {
        bool check = args.Length == 1 && args[0] == "--check";
        try
        {
            string root = AppDomain.CurrentDomain.BaseDirectory;
            string java = Path.Combine(root, "runtime", "bin", check ? "java.exe" : "javaw.exe");
            if (!File.Exists(java) || !File.Exists(Path.Combine(root, "app", "terminal.jar")))
                throw new FileNotFoundException("Keep JavaFXTerminal.exe together with its app and runtime folders. Extract the entire ZIP before running it.");
            ProcessStartInfo start = new ProcessStartInfo(java);
            start.WorkingDirectory = root;
            start.UseShellExecute = false;
            start.CreateNoWindow = true;
            start.Arguments = check ? "-version" : "-cp \"app\\terminal.jar;app\\lib\\*\" org.example.terminal.TerminalApp";
            if (check)
            {
                start.RedirectStandardOutput = true;
                start.RedirectStandardError = true;
                using (Process process = Process.Start(start))
                {
                    string output = process.StandardOutput.ReadToEnd() + process.StandardError.ReadToEnd();
                    process.WaitForExit();
                    Console.WriteLine(output);
                    return process.ExitCode;
                }
            }
            Process.Start(start).Dispose();
            return 0;
        }
        catch (Exception exception)
        {
            if (check) Console.Error.WriteLine(exception.Message);
            else MessageBox.Show(exception.Message, "JavaFX Terminal", MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }
}
