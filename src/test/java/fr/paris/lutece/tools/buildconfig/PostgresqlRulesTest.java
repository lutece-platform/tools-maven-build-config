/*
 * Copyright (c) 2002-2026, City of Paris
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 *
 *  1. Redistributions of source code must retain the above copyright notice
 *     and the following disclaimer.
 *
 *  2. Redistributions in binary form must reproduce the above copyright notice
 *     and the following disclaimer in the documentation and/or other materials
 *     provided with the distribution.
 *
 *  3. Neither the name of 'Mairie de Paris' nor 'Lutece' nor the names of its
 *     contributors may be used to endorse or promote products derived from
 *     this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDERS OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 *
 * License 1.0
 */
package fr.paris.lutece.tools.buildconfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Properties;

import org.junit.jupiter.api.Test;

import fr.paris.lutece.utils.sql.SqlRegexpHelper;

/**
 * Witness lines and guard of the PostgreSQL rewriting rules of ant/build.properties, applied line by line by
 * {@link SqlRegexpHelper} (plugin-liquibase at startup, the same rules as the Ant database initialization).
 */
public class PostgresqlRulesTest
{
    private static final String BUILD_PROPERTIES = "/build-config/ant/build.properties";
    private static final String POSTGRESQL = "postgresql";
    private static final String HSQLDB = "hsqldb";
    private static final int ONE_MEGABYTE = 1024 * 1024;
    private static final Duration TIME_BOUND = Duration.ofSeconds( 2 );

    private static SqlRegexpHelper helper( String strDbms ) throws Exception
    {
        return new SqlRegexpHelper( ( ) -> PostgresqlRulesTest.class.getResourceAsStream( BUILD_PROPERTIES ), strDbms );
    }

    private static Properties buildProperties( ) throws IOException
    {
        Properties properties = new Properties( );
        try ( InputStream in = PostgresqlRulesTest.class.getResourceAsStream( BUILD_PROPERTIES ) )
        {
            assertNotNull( in, BUILD_PROPERTIES );
            properties.load( in );
        }
        return properties;
    }

    /**
     * LUT-36234 : BOOLEAN columns are written SMALLINT with 0 / 1 defaults and values, as the core binds and reads every flag as
     * an integer.
     */
    @Test
    public void testBooleanColumnsAreRewrittenAsSmallint( ) throws Exception
    {
        SqlRegexpHelper postgresql = helper( POSTGRESQL );

        assertEquals( "  is_active SMALLINT NOT NULL,", postgresql.filter( "  is_active BOOLEAN NOT NULL," ) );
        assertEquals( "  is_open SMALLINT DEFAULT 0 NOT NULL,", postgresql.filter( "  is_open BOOLEAN DEFAULT FALSE NOT NULL," ) );
        assertEquals( "  enable SMALLINT DEFAULT 1 NOT NULL, ", postgresql.filter( "  enable BOOLEAN DEFAULT TRUE NOT NULL, " ) );
        assertEquals( "\tis_facet SMALLINT default 0,", postgresql.filter( "\tis_facet boolean default false," ) );
        assertEquals( "  is_locked SMALLINT,", postgresql.filter( "  is_locked boolean," ) );
        assertEquals( "ALTER TABLE appointment_form ADD COLUMN is_anonymizable SMALLINT NOT NULL DEFAULT 0;",
                postgresql.filter( "ALTER TABLE appointment_form ADD COLUMN is_anonymizable BOOLEAN NOT NULL DEFAULT FALSE;" ) );

        // TRUE / FALSE values written into such a column
        assertEquals( "(1,'site','Site','Site',1,1,0,0,0);", postgresql.filter( "(1,'site','Site','Site',true,true,false,false,false);" ) );
        assertEquals( "UPDATE core_admin_right SET is_external_feature = 0 ;",
                postgresql.filter( "UPDATE core_admin_right SET is_external_feature = false ;" ) );
        assertEquals( "('forms.lucene.lock',null,0,NULL,NULL,NULL);", postgresql.filter( "('forms.lucene.lock',null,false,NULL,NULL,NULL);" ) );
    }

    /**
     * LUT-36234 : what is not a BOOLEAN type nor a TRUE / FALSE value stays as it is.
     */
    @Test
    public void testBooleanRulesLeaveStringsAndIdentifiersAlone( ) throws Exception
    {
        SqlRegexpHelper postgresql = helper( POSTGRESQL );
        String [ ] unchanged = {
            "INSERT INTO t ( type ) VALUES ( 'boolean' );",
            "  is_boolean_x INT DEFAULT 0 NOT NULL,",
            "  boolean_value VARCHAR(5),",
            "INSERT INTO core_datastore VALUES ('core.daemon.indexer.onStartUp', 'true');",
            "SELECT e.id_entry, 'confirm_field', CASE e.confirm_field WHEN 1 THEN 'true' ELSE 'false' END, 0",
            "-- add alternative state (set if a task returns false)",
            "SELECT setval(pg_get_serial_sequence('t', 'id'), COALESCE(MAX(id), 0) + 1, false) FROM t;",
            "SELECT setval('t_id_seq', 5, false);",
            "SELECT set_config('search_path', 'public', false);",
        };
        for ( String strLine : unchanged )
        {
            assertEquals( strLine, postgresql.filter( strLine ) );
        }

        // a line that calls setval or set_config is left as it is, the value before the call too
        String strSetval = "INSERT INTO t VALUES (1, true); SELECT setval('t_id_seq', 5, false);";
        assertEquals( strSetval, postgresql.filter( strSetval ) );
        // several values on one line, with spaces
        assertEquals( "INSERT INTO t VALUES ( 1 ,0, 1 ),(0,  1);", postgresql.filter( "INSERT INTO t VALUES ( TRUE ,false, true ),(FALSE,  True);" ) );
        // not a value : left as it is
        assertEquals( "x = trueish, y = (true_x), 'a,true'", postgresql.filter( "x = trueish, y = (true_x), 'a,true'" ) );

        // the setval written by rule 26 keeps its boolean argument
        String strModify = postgresql.filter( "ALTER TABLE t MODIFY id int NOT NULL AUTO_INCREMENT;" );
        assertTrue( strModify.endsWith( "COALESCE(MAX(id), 0) + 1, false) FROM t;" ), strModify );
    }

    /**
     * LUT-36234 : the BOOLEAN rules are PostgreSQL only.
     */
    @Test
    public void testOtherEnginesKeepBoolean( ) throws Exception
    {
        String strLine = "  is_open BOOLEAN DEFAULT FALSE NOT NULL,";
        String strValues = "(1,'site','Site','Site',true,true,false,false,false);";
        for ( String strDbms : new String [ ] { "mysql", "mariadb", "hsqldb" } )
        {
            SqlRegexpHelper other = helper( strDbms );
            assertEquals( strLine, other.filter( strLine ), strDbms );
            assertEquals( strValues, other.filter( strValues ), strDbms );
        }
    }

    /**
     * LUT-36257, LUT-36258 : double quotes and backquotes inside string literals are kept. Real lines of lutece-core
     * (init_db_lutece_core.sql, update_db_lutece_core-4.4.0-5.0.0.sql) and plugin-html (init_db_html.sql).
     */
    @Test
    public void testQuotesInsideStringLiteralsAreKept( ) throws Exception
    {
        SqlRegexpHelper postgresql = helper( POSTGRESQL );
        String [ ] unchanged = {
            "INSERT INTO core_admin_security_header (name, value, description) VALUES ('Content-Security-Policy', 'default-src ''self''', "
                    + "'Directives are \"\"default-src ''self''\"\" by default');",
            "\t(4, '<p><a class=\"btn btn-primary\" href=\"jsp/admin/AdminLogin.jsp\" target=\"\"><span class=\"fa fa-door-open\">&nbsp;</span></a></p>', 1),",
            "INSERT INTO core_datastore VALUES ('core.advanced_parameters.email_pattern', "
                    + "'^[\\\\w_.\\\\-!\\\\#$\\\\%\\\\&''\\\\*\\\\+\\\\/\\\\=\\\\?\\\\^\\\\`\\\\}\\\\{\\\\|\\\\~]+@[\\\\w_.\\\\-]+\\\\.[\\\\w]+$');",
        };
        for ( String strLine : unchanged )
        {
            assertEquals( strLine, postgresql.filter( strLine ) );
        }

        // the backquoted identifiers (rule 23) and the '`' strings (rule 24) are still rewritten
        assertEquals( "ALTER TABLE t ADD rank INT;", postgresql.filter( "ALTER TABLE t ADD `rank` INT;" ) );
        assertEquals( "UPDATE t SET c = REPLACE(c, '&#96;', chr(96));", postgresql.filter( "UPDATE t SET c = REPLACE(c, '&#96;', '`');" ) );
    }

    /**
     * LUT-36257, LUT-36258 : the PostgreSQL list no longer refers to rules 13 and 14, and every rule of the list is defined.
     */
    @Test
    public void testPostgresqlListHasNoRemovedRule( ) throws Exception
    {
        Properties properties = buildProperties( );
        String [ ] ids = properties.getProperty( "regexp." + POSTGRESQL + ".list" ).split( "," );
        assertEquals( 29, ids.length );
        for ( String strId : ids )
        {
            assertFalse( "13".equals( strId.trim( ) ) || "14".equals( strId.trim( ) ), strId );
            assertNotNull( properties.getProperty( "regexp." + POSTGRESQL + "." + strId.trim( ) ), "rule " + strId );
        }
        assertEquals( null, properties.getProperty( "regexp." + POSTGRESQL + ".13" ) );
        assertEquals( null, properties.getProperty( "regexp." + POSTGRESQL + ".14" ) );
    }

    /**
     * Guard (LUT-36044, LUT-36234, LUT-36242) : each PostgreSQL and HSQLDB rule, applied alone, stays within a time bound on 1 MB
     * lines without spaces, such as the hexadecimal images of init_db_document_data_sample.sql. A rule that backtracks on such a line
     * (the former rule 12, [^ ]+ auto_increment) runs for hours.
     */
    @Test
    public void testEveryPostgresqlRuleIsLinearOnLongLines( ) throws Exception
    {
        assertEveryRuleIsLinearOnLongLines( POSTGRESQL );
    }

    @Test
    public void testEveryHsqldbRuleIsLinearOnLongLines( ) throws Exception
    {
        assertEveryRuleIsLinearOnLongLines( HSQLDB );
    }

    private static void assertEveryRuleIsLinearOnLongLines( String strDbms ) throws Exception
    {
        Properties properties = buildProperties( );
        String strList = properties.getProperty( "regexp." + strDbms + ".list" );
        assertNotNull( strList );

        String [ ] lines = {
            "x".repeat( ONE_MEGABYTE ),
            ",0x" + "A".repeat( ONE_MEGABYTE ),
            "(" + "0123456789ABCDEF".repeat( ONE_MEGABYTE / 16 ) + ");",
            "UPDATE core_stylesheet SET source = 0x" + "3c3f786d6c20".repeat( ONE_MEGABYTE / 12 ) + ";",
            "= ".repeat( ONE_MEGABYTE / 2 ),
            "=" + " ".repeat( ONE_MEGABYTE ),
            ",".repeat( ONE_MEGABYTE ),
            "=".repeat( ONE_MEGABYTE ),
            "'".repeat( ONE_MEGABYTE ),
            "`".repeat( ONE_MEGABYTE ),
            "true,".repeat( ONE_MEGABYTE / 5 ),
            "(true),".repeat( ONE_MEGABYTE / 7 ),
            "= false ".repeat( ONE_MEGABYTE / 8 ),
            "(false".repeat( ONE_MEGABYTE / 6 ),
            "setval(".repeat( ONE_MEGABYTE / 7 ) + ",false)",
            "--precondition-sql-check".repeat( ONE_MEGABYTE / 24 ),
        };

        int nRules = 0;
        for ( String strIndex : strList.split( "," ) )
        {
            String strKey = strIndex.trim( );
            if ( strKey.isEmpty( ) )
            {
                continue;
            }
            SqlRegexpHelper single = singleRule( properties, strDbms, strKey );
            for ( String strLine : lines )
            {
                assertTimeoutPreemptively( TIME_BOUND, ( ) -> single.filter( strLine ),
                        ( ) -> "rule " + strDbms + "." + strKey + " on a line starting with " + strLine.substring( 0, 24 ) );
            }
            nRules++;
        }
        assertFalse( nRules == 0 );
    }

    private static SqlRegexpHelper singleRule( Properties properties, String strDbms, String strIndex ) throws Exception
    {
        Properties single = new Properties( );
        single.setProperty( "regexp." + strDbms + ".list", strIndex );
        single.setProperty( "regexp." + strDbms + "." + strIndex, properties.getProperty( "regexp." + strDbms + "." + strIndex ) );
        single.setProperty( "replace." + strDbms + "." + strIndex, properties.getProperty( "replace." + strDbms + "." + strIndex, "" ) );
        ByteArrayOutputStream out = new ByteArrayOutputStream( );
        single.store( out, null );
        byte [ ] bytes = out.toByteArray( );
        return new SqlRegexpHelper( ( ) -> new ByteArrayInputStream( bytes ), strDbms );
    }
}
